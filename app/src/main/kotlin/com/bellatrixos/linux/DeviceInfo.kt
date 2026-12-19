package com.bellatrixos.linux

import android.app.ActivityManager
import android.app.usage.StorageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaCodecList
import android.media.MediaDrm
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import android.os.storage.StorageManager
import android.telephony.TelephonyManager
import android.util.DisplayMetrics
import android.view.Display
import android.view.Surface
import android.view.WindowManager
import com.bellatrixos.widgets.lang.Lst
import com.bellatrixos.widgets.lang.Null
import com.bellatrixos.widgets.lang.Num
import com.bellatrixos.widgets.lang.Obj
import com.bellatrixos.widgets.lang.Str
import com.bellatrixos.widgets.lang.Value
import com.bellatrixos.widgets.lang.bool
import java.io.File
import java.net.NetworkInterface
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Deep Android hardware, telemetry and system collector (DevCheck-level) built strictly on public Android APIs,
 * read-only system properties and whatever /proc and /sys files the app process is allowed to read.
 *
 * Used by both [PhoneBridge] (`bellatrix sysinfo [section]`, enriched `bellatrix battery`) and [ProcShim]
 * (live `/proc/stat`, `/proc/loadavg`, `/proc/net/dev`, `/proc/vmstat`, `/sys/class/{power_supply,thermal,hwmon,net,kgsl}`
 * and `/run/user/0/bellatrix/sysinfo.json`).
 */
class DeviceInfo(
    private val context: Context,
    private val gpuState: (() -> Map<String, Value>)? = null,
) {
    /** Fast live telemetry snapshot fed into [ProcShim] and `/run/user/0/bellatrix/sysinfo.json` every ~1s. */
    data class LiveCpu(
        val cores: Int,
        val onlineCores: Int,
        val totalUsagePct: Double,
        val policyUsages: List<Pair<List<Int>, Double>>,
        val curFreqsKHz: Map<Int, Long>,
        val maxFreqsKHz: Map<Int, Long>,
        val modelName: String,
    )

    data class LiveNetIface(
        val name: String,
        val rxBytes: Long,
        val txBytes: Long,
        val rxPackets: Long,
        val txPackets: Long,
        val operState: String,
        val mtu: Int,
        val linkMbps: Int,
        val isWireless: Boolean,
    )

    data class LiveBattery(
        val level: Int,
        val scale: Int,
        val charging: Boolean,
        val statusWord: String,
        val sysfsStatus: String,
        val plugged: String?,
        val health: String?,
        val sysfsHealth: String,
        val technology: String?,
        val tempC: Double?,
        val voltageV: Double?,
        val currentMa: Int?,
        val currentAvgMa: Int?,
        val watts: Double?,
        val chargeCounterMah: Int?,
        val energyCounterNwh: Long?,
        val designCapacityMah: Int?,
        val cycles: Int?,
        val chargeTimeS: Long?,
        val maxCurrentMa: Int?,
        val maxVoltageV: Double?,
        val present: Boolean,
        val powerSaveMode: Boolean,
        val doze: Boolean,
        val interactive: Boolean,
    )

    data class LiveThermalZone(
        val index: Int,
        val type: String,
        val tempC: Double,
    )

    data class LiveGpu(
        val model: String?,
        val busyPct: Double?,
        val curFreqHz: Long?,
        val maxFreqHz: Long?,
        val tempC: Double?,
    )

    data class LiveSnapshot(
        val timestampMs: Long,
        val cpu: LiveCpu,
        val memInfoKb: Map<String, Long>,
        val battery: LiveBattery,
        val thermalStatus: String,
        val thermalHeadroom: Double?,
        val thermalZones: List<LiveThermalZone>,
        val netIfaces: List<LiveNetIface>,
        val activeTransport: String,
        val gpu: LiveGpu,
        val uptimeS: Double,
        val deepSleepS: Double,
    )

    // --- Cached time_in_state state for delta-based real CPU utilization ---
    private val timeStateLock = Any()
    private val lastPolicyTicks = HashMap<String, Pair<Long, Long>>() // policyName -> (weightedActive, total)

    // --- Cached slow/static probes ---
    private val cachedEglGpu: Map<String, Value> by lazy { probeEglGpu() }
    private val cachedWidevine: Map<String, Value> by lazy { probeWidevine() }
    private val cachedDesignCapacityMah: Int? by lazy { probeDesignCapacityMah() }
    private val cachedCpuStatic: CpuStatic by lazy { probeCpuStatic() }
    private val cachedSystemProps: Map<String, String> by lazy { probeSystemProps() }

    /** Reads a live snapshot cheaply (no Camera/Codec/Sensor/EGL enumeration). */
    fun liveSnapshot(): LiveSnapshot {
        val now = System.currentTimeMillis()
        val uptimeS = SystemClock.elapsedRealtime() / 1000.0
        val awakeS = SystemClock.uptimeMillis() / 1000.0
        val deepSleepS = (uptimeS - awakeS).coerceAtLeast(0.0)
        return LiveSnapshot(
            timestampMs = now,
            cpu = collectLiveCpu(),
            memInfoKb = readMemInfoKb(),
            battery = collectLiveBattery(),
            thermalStatus = readThermalStatus(),
            thermalHeadroom = readThermalHeadroom(1),
            thermalZones = readThermalZones(),
            netIfaces = readLiveNetIfaces(),
            activeTransport = activeTransportName(),
            gpu = collectLiveGpu(),
            uptimeS = uptimeS,
            deepSleepS = deepSleepS,
        )
    }

    /** Full or sectioned JSON object for `bellatrix sysinfo [section]`. */
    fun query(section: String?): Value {
        val key = section?.lowercase(Locale.ROOT)?.trim().orEmpty().ifEmpty { "all" }
        return when (key) {
            "all" ->
                Obj(
                    mapOf(
                        "system" to systemObj(),
                        "cpu" to cpuObj(),
                        "gpu" to gpuObj(),
                        "memory" to memoryObj(),
                        "storage" to storageObj(),
                        "battery" to batteryObj(),
                        "thermal" to thermalObj(),
                        "network" to networkObj(),
                        "display" to displayObj(),
                        "sensors" to sensorsLst(),
                        "cameras" to camerasLst(),
                        "audio" to audioObj(),
                        "codecs" to codecsObj(),
                    ),
                )
            "system" -> systemObj()
            "cpu" -> cpuObj()
            "gpu" -> gpuObj()
            "memory", "mem", "ram" -> memoryObj()
            "storage", "disk" -> storageObj()
            "battery", "bat", "power" -> batteryObj()
            "thermal", "temps", "temp" -> thermalObj()
            "network", "net" -> networkObj()
            "display", "screen" -> displayObj()
            "sensors" -> sensorsLst()
            "cameras", "camera" -> camerasLst()
            "audio" -> audioObj()
            "codecs", "codec" -> codecsObj()
            else -> throw IllegalArgumentException(
                "unknown section '$section' (use: all, system, cpu, gpu, memory, storage, battery, thermal, network, display, sensors, cameras, audio, codecs)",
            )
        }
    }

    /** Compact live JSON snapshot for `/run/user/0/bellatrix/sysinfo.json` (read by btop / fastfetch / scripts). */
    fun liveJson(
        snap: LiveSnapshot,
        load1: Double,
        load5: Double,
        load15: Double,
    ): String {
        val obj =
            Obj(
                mapOf(
                    "ts" to num(snap.timestampMs / 1000.0),
                    "uptime" to num(round2(snap.uptimeS)),
                    "deepSleep" to num(round2(snap.deepSleepS)),
                    "loadavg" to Lst(listOf(num(round2(load1)), num(round2(load5)), num(round2(load15)))),
                    "soc" to str(cachedCpuStatic.socName),
                    "model" to str(Build.MODEL),
                    "manufacturer" to str(Build.MANUFACTURER),
                    "androidVersion" to str(Build.VERSION.RELEASE),
                    "sdkInt" to num(Build.VERSION.SDK_INT),
                    "cpu" to
                        Obj(
                            mapOf(
                                "name" to str(snap.cpu.modelName),
                                "cores" to num(snap.cpu.cores),
                                "online" to num(snap.cpu.onlineCores),
                                "usage" to num(round1(snap.cpu.totalUsagePct)),
                                "freqsMHz" to Lst((0 until snap.cpu.cores).map { c -> snap.cpu.curFreqsKHz[c]?.let { num(it / 1000) } ?: Null }),
                                "maxFreqsMHz" to Lst((0 until snap.cpu.cores).map { c -> snap.cpu.maxFreqsKHz[c]?.let { num(it / 1000) } ?: Null }),
                            ),
                        ),
                    "gpu" to
                        Obj(
                            mapOf(
                                "model" to optStr(snap.gpu.model ?: cachedEglGpu["renderer"]?.toString()?.takeIf { it != "null" }),
                                "busy" to optNum(snap.gpu.busyPct?.let(::round1)),
                                "freqMHz" to optNum(snap.gpu.curFreqHz?.let { it / 1_000_000L }),
                                "maxFreqMHz" to optNum(snap.gpu.maxFreqHz?.let { it / 1_000_000L }),
                                "temp" to optNum(snap.gpu.tempC?.let(::round1)),
                            ),
                        ),
                    "battery" to batteryToObj(snap.battery),
                    "thermal" to
                        Obj(
                            mapOf(
                                "status" to str(snap.thermalStatus),
                                "headroom" to optNum(snap.thermalHeadroom?.let(::round2)),
                                "zones" to
                                    Lst(
                                        snap.thermalZones.map { z ->
                                            Obj(mapOf("id" to num(z.index), "type" to str(z.type), "temp" to num(round1(z.tempC))))
                                        },
                                    ),
                            ),
                        ),
                    "network" to
                        Obj(
                            mapOf(
                                "transport" to str(snap.activeTransport),
                                "interfaces" to
                                    Lst(
                                        snap.netIfaces.map { i ->
                                            Obj(
                                                mapOf(
                                                    "name" to str(i.name),
                                                    "rxBytes" to num(i.rxBytes),
                                                    "txBytes" to num(i.txBytes),
                                                    "rxPackets" to num(i.rxPackets),
                                                    "txPackets" to num(i.txPackets),
                                                    "state" to str(i.operState),
                                                    "mtu" to num(i.mtu),
                                                    "speedMbps" to num(i.linkMbps),
                                                ),
                                            )
                                        },
                                    ),
                            ),
                        ),
                ),
            )
        return com.bellatrixos.widgets.lang.Json.write(obj) ?: "{}"
    }

    /** Enriched `bellatrix battery` payload (preserves all legacy fields and adds power/capacity telemetry). */
    fun batteryObj(): Obj = batteryToObj(collectLiveBattery())

    private fun batteryToObj(b: LiveBattery): Obj =
        Obj(
            mapOf(
                // Legacy fields kept 100% compatible with existing scripts/widgets
                "level" to num(b.level),
                "charging" to bool(b.charging),
                "status" to str(b.statusWord),
                "plugged" to optStr(b.plugged),
                "saver" to bool(b.powerSaveMode),
                "temp" to optNum(b.tempC),
                "voltage" to optNum(b.voltageV),
                "health" to optStr(b.health),
                "technology" to optStr(b.technology),
                "cycles" to optNum(b.cycles),
                // DevCheck-level fields
                "scale" to num(b.scale),
                "present" to bool(b.present),
                "current" to optNum(b.currentMa),
                "currentAvg" to optNum(b.currentAvgMa),
                "watts" to optNum(b.watts),
                "chargeCounter" to optNum(b.chargeCounterMah),
                "energyCounter" to optNum(b.energyCounterNwh),
                "designCapacity" to optNum(b.designCapacityMah),
                "chargeTime" to optNum(b.chargeTimeS),
                "maxCurrent" to optNum(b.maxCurrentMa),
                "maxVoltage" to optNum(b.maxVoltageV),
                "doze" to bool(b.doze),
                "interactive" to bool(b.interactive),
            ),
        )

    // -------------------------------------------------------------------------
    // CPU / SoC
    // -------------------------------------------------------------------------

    private data class CpuStatic(
        val socManufacturer: String?,
        val socModel: String?,
        val socName: String,
        val hardware: String?,
        val board: String?,
        val bogomips: String?,
        val features: List<String>,
        val coreParts: Map<Int, String>,
        val coreImpls: Map<Int, String>,
        val coreArchs: Map<Int, String>,
    )

    private fun probeCpuStatic(): CpuStatic {
        val lines = readLines("/proc/cpuinfo")
        var currentCpu = -1
        var hardware: String? = null
        var bogomips: String? = null
        var features: List<String> = emptyList()
        val coreParts = HashMap<Int, String>()
        val coreImpls = HashMap<Int, String>()
        val coreArchs = HashMap<Int, String>()
        var modelName: String? = null

        for (raw in lines) {
            val idx = raw.indexOf(':')
            if (idx < 0) continue
            val k = raw.substring(0, idx).trim().lowercase(Locale.ROOT)
            val v = raw.substring(idx + 1).trim()
            when (k) {
                "processor" -> currentCpu = v.toIntOrNull() ?: currentCpu
                "hardware" -> if (hardware.isNullOrBlank() && v.isNotBlank()) hardware = v
                "model name" -> if (modelName.isNullOrBlank() && v.isNotBlank()) modelName = v
                "bogomips" -> if (bogomips == null && v.isNotBlank()) bogomips = v
                "features", "flags" -> if (features.isEmpty() && v.isNotBlank()) features = v.split(Regex("\\s+")).filter { it.isNotBlank() }
                "cpu part" -> if (currentCpu >= 0) coreParts[currentCpu] = v
                "cpu implementer" -> if (currentCpu >= 0) coreImpls[currentCpu] = v
                "cpu architecture" -> if (currentCpu >= 0) coreArchs[currentCpu] = v
            }
        }

        val socMfg =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Build.SOC_MANUFACTURER.takeIf { it.isNotBlank() && it != Build.UNKNOWN }
            } else {
                null
            } ?: cachedSystemProps["ro.soc.manufacturer"]?.takeIf { it.isNotBlank() }

        val socModel =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Build.SOC_MODEL.takeIf { it.isNotBlank() && it != Build.UNKNOWN }
            } else {
                null
            } ?: cachedSystemProps["ro.soc.model"]?.takeIf { it.isNotBlank() }
                ?: cachedSystemProps["ro.hardware.chipname"]?.takeIf { it.isNotBlank() }
                ?: cachedSystemProps["ro.board.platform"]?.takeIf { it.isNotBlank() }

        val hw = hardware ?: Build.HARDWARE.takeIf { it.isNotBlank() && it != Build.UNKNOWN }
        val board = Build.BOARD.takeIf { it.isNotBlank() && it != Build.UNKNOWN }
        val socName =
            buildString {
                if (!socMfg.isNullOrBlank()) append(socMfg).append(' ')
                when {
                    !socModel.isNullOrBlank() -> append(socModel)
                    !hw.isNullOrBlank() -> append(hw)
                    !modelName.isNullOrBlank() -> append(modelName)
                    else -> append("ARM64 SoC")
                }
            }.trim()

        return CpuStatic(
            socManufacturer = socMfg,
            socModel = socModel,
            socName = socName,
            hardware = hw,
            board = board,
            bogomips = bogomips,
            features = features,
            coreParts = coreParts,
            coreImpls = coreImpls,
            coreArchs = coreArchs,
        )
    }

    private fun collectLiveCpu(): LiveCpu {
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val curFreqs = HashMap<Int, Long>()
        val maxFreqs = HashMap<Int, Long>()
        var online = 0

        for (c in 0 until cores) {
            val base = "/sys/devices/system/cpu/cpu$c"
            val isOnline = readText("$base/online")?.trim()?.let { it == "1" } ?: true
            if (isOnline) online++
            readText("$base/cpufreq/scaling_cur_freq")?.trim()?.toLongOrNull()?.let { curFreqs[c] = it }
            readText("$base/cpufreq/cpuinfo_max_freq")?.trim()?.toLongOrNull()?.let { maxFreqs[c] = it }
                ?: readText("$base/cpufreq/scaling_max_freq")?.trim()?.toLongOrNull()?.let { maxFreqs[c] = it }
        }

        // Compute frequency-weighted policy utilization from /sys/devices/system/cpu/cpufreq/policy*/stats/time_in_state
        val policyUsages = ArrayList<Pair<List<Int>, Double>>()
        val policyDir = File("/sys/devices/system/cpu/cpufreq")
        val policies = runCatching { policyDir.listFiles { f -> f.isDirectory && f.name.startsWith("policy") } }.getOrNull().orEmpty().sortedBy { it.name }

        var weightedSum = 0.0
        var coreWeight = 0

        for (p in policies) {
            val affected =
                readText("${p.path}/affected_cpus")
                    ?.trim()
                    ?.split(Regex("\\s+"))
                    ?.mapNotNull { it.toIntOrNull() }
                    ?.takeIf { it.isNotEmpty() }
                    ?: continue
            val maxF =
                readText("${p.path}/cpuinfo_max_freq")?.trim()?.toLongOrNull()
                    ?: affected.mapNotNull { maxFreqs[it] }.maxOrNull()
                    ?: 1L
            val minF = readText("${p.path}/cpuinfo_min_freq")?.trim()?.toLongOrNull() ?: 0L
            val stateLines = readLines("${p.path}/stats/time_in_state")
            var activeWeighted = 0L
            var totalTicks = 0L
            for (line in stateLines) {
                val parts = line.trim().split(Regex("\\s+"))
                if (parts.size < 2) continue
                val freq = parts[0].toLongOrNull() ?: continue
                val ticks = parts[1].toLongOrNull() ?: continue
                totalTicks += ticks
                // Estimate proportional load from residency above min idle frequency
                val ratio =
                    if (maxF > minF) ((freq - minF).toDouble() / (maxF - minF)).coerceIn(0.05, 1.0)
                    else 0.5
                activeWeighted += (ticks * ratio * 100.0).toLong()
            }

            val usagePct =
                if (totalTicks > 0L) {
                    val prev = synchronized(timeStateLock) { lastPolicyTicks.put(p.name, activeWeighted to totalTicks) }
                    if (prev != null && totalTicks > prev.second) {
                        val dAct = (activeWeighted - prev.first).coerceAtLeast(0L)
                        val dTot = (totalTicks - prev.second).coerceAtLeast(1L)
                        (dAct.toDouble() / dTot.toDouble()).coerceIn(0.0, 100.0)
                    } else {
                        // First sample fallback: instantaneous frequency ratio
                        val cur = affected.mapNotNull { curFreqs[it] }.average().takeIf { !it.isNaN() } ?: minF.toDouble()
                        if (maxF > minF) (((cur - minF) / (maxF - minF)) * 100.0).coerceIn(0.0, 100.0) else 0.0
                    }
                } else {
                    val cur = affected.mapNotNull { curFreqs[it] }.average().takeIf { !it.isNaN() } ?: minF.toDouble()
                    if (maxF > minF) (((cur - minF) / (maxF - minF)) * 100.0).coerceIn(0.0, 100.0) else 0.0
                }

            policyUsages += affected to usagePct
            weightedSum += usagePct * affected.size
            coreWeight += affected.size
        }

        val totalUsage =
            if (coreWeight > 0) {
                (weightedSum / coreWeight).coerceIn(0.0, 100.0)
            } else {
                // Fallback when cpufreq stats are unavailable: average freq ratio across cores
                val ratios =
                    (0 until cores).mapNotNull { c ->
                        val cur = curFreqs[c] ?: return@mapNotNull null
                        val mx = maxFreqs[c]?.takeIf { it > 0 } ?: return@mapNotNull null
                        (cur.toDouble() / mx.toDouble()) * 100.0
                    }
                if (ratios.isNotEmpty()) ratios.average().coerceIn(0.0, 100.0) else 0.0
            }

        return LiveCpu(
            cores = cores,
            onlineCores = online.coerceAtLeast(1),
            totalUsagePct = totalUsage,
            policyUsages = policyUsages,
            curFreqsKHz = curFreqs,
            maxFreqsKHz = maxFreqs,
            modelName = cachedCpuStatic.socName,
        )
    }

    private fun cpuObj(): Obj {
        val st = cachedCpuStatic
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val coreList = ArrayList<Value>(cores)
        for (c in 0 until cores) {
            val base = "/sys/devices/system/cpu/cpu$c"
            val cpufreq = "$base/cpufreq"
            val impl = st.coreImpls[c]
            val part = st.coreParts[c]
            val archName = decodeArmCore(impl, part)
            coreList +=
                Obj(
                    mapOf(
                        "id" to num(c),
                        "online" to bool(readText("$base/online")?.trim()?.let { it == "1" } ?: true),
                        "implementer" to optStr(impl),
                        "part" to optStr(part),
                        "architecture" to optStr(st.coreArchs[c]),
                        "microarch" to optStr(archName),
                        "clusterId" to optNum(readText("$base/topology/physical_package_id")?.trim()?.toIntOrNull()),
                        "coreId" to optNum(readText("$base/topology/core_id")?.trim()?.toIntOrNull()),
                        "siblings" to optStr(readText("$base/topology/core_siblings_list")?.trim()),
                        "curFreqKHz" to optNum(readText("$cpufreq/scaling_cur_freq")?.trim()?.toLongOrNull()),
                        "minFreqKHz" to optNum(readText("$cpufreq/cpuinfo_min_freq")?.trim()?.toLongOrNull()),
                        "maxFreqKHz" to optNum(readText("$cpufreq/cpuinfo_max_freq")?.trim()?.toLongOrNull()),
                        "scalingMinKHz" to optNum(readText("$cpufreq/scaling_min_freq")?.trim()?.toLongOrNull()),
                        "scalingMaxKHz" to optNum(readText("$cpufreq/scaling_max_freq")?.trim()?.toLongOrNull()),
                        "governor" to optStr(readText("$cpufreq/scaling_governor")?.trim()),
                        "driver" to optStr(readText("$cpufreq/scaling_driver")?.trim()),
                    ),
                )
        }

        val policies =
            runCatching {
                File("/sys/devices/system/cpu/cpufreq").listFiles { f -> f.isDirectory && f.name.startsWith("policy") }
            }.getOrNull().orEmpty().sortedBy { it.name }.map { p ->
                val affected = readText("${p.path}/affected_cpus")?.trim()?.split(Regex("\\s+"))?.mapNotNull { it.toIntOrNull() }.orEmpty()
                val availFreqs = readText("${p.path}/scaling_available_frequencies")?.trim()?.split(Regex("\\s+"))?.mapNotNull { it.toLongOrNull() }.orEmpty()
                val availGovs = readText("${p.path}/scaling_available_governors")?.trim()?.split(Regex("\\s+"))?.filter { it.isNotBlank() }.orEmpty()
                val timeInState =
                    readLines("${p.path}/stats/time_in_state").mapNotNull { line ->
                        val parts = line.trim().split(Regex("\\s+"))
                        val f = parts.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
                        val t = parts.getOrNull(1)?.toLongOrNull() ?: return@mapNotNull null
                        Obj(mapOf("freqKHz" to num(f), "ticks" to num(t)))
                    }
                Obj(
                    mapOf(
                        "name" to str(p.name),
                        "cpus" to Lst(affected.map(::num)),
                        "curFreqKHz" to optNum(readText("${p.path}/scaling_cur_freq")?.trim()?.toLongOrNull()),
                        "minFreqKHz" to optNum(readText("${p.path}/cpuinfo_min_freq")?.trim()?.toLongOrNull()),
                        "maxFreqKHz" to optNum(readText("${p.path}/cpuinfo_max_freq")?.trim()?.toLongOrNull()),
                        "governor" to optStr(readText("${p.path}/scaling_governor")?.trim()),
                        "driver" to optStr(readText("${p.path}/scaling_driver")?.trim()),
                        "availableGovernors" to Lst(availGovs.map(::str)),
                        "availableFreqsKHz" to Lst(availFreqs.map(::num)),
                        "totalTransitions" to optNum(readText("${p.path}/stats/total_trans")?.trim()?.toLongOrNull()),
                        "timeInState" to Lst(timeInState),
                    ),
                )
            }

        return Obj(
            mapOf(
                "socName" to str(st.socName),
                "socManufacturer" to optStr(st.socManufacturer),
                "socModel" to optStr(st.socModel),
                "hardware" to optStr(st.hardware),
                "board" to optStr(st.board),
                "platform" to optStr(cachedSystemProps["ro.board.platform"]),
                "abis" to Lst(Build.SUPPORTED_ABIS.map(::str)),
                "is64Bit" to bool(Build.SUPPORTED_64_BIT_ABIS.isNotEmpty()),
                "cores" to num(cores),
                "bogomips" to optStr(st.bogomips),
                "features" to Lst(st.features.map(::str)),
                "clusterList" to Lst(policies),
                "coreDetails" to Lst(coreList),
            ),
        )
    }

    // -------------------------------------------------------------------------
    // GPU & Graphics
    // -------------------------------------------------------------------------

    private fun collectLiveGpu(): LiveGpu {
        val kgsl = "/sys/class/kgsl/kgsl-3d0"
        val model = readText("$kgsl/gpu_model")?.trim()?.takeIf { it.isNotBlank() }
        val busyPct =
            readText("$kgsl/gpu_busy_percentage")?.trim()?.removeSuffix("%")?.trim()?.toDoubleOrNull()
                ?: readText("$kgsl/gpubusy")?.trim()?.split(Regex("\\s+"))?.let { parts ->
                    val busy = parts.getOrNull(0)?.toDoubleOrNull()
                    val total = parts.getOrNull(1)?.toDoubleOrNull()
                    if (busy != null && total != null && total > 0) ((busy / total) * 100.0).coerceIn(0.0, 100.0) else null
                }
        val curFreqHz =
            readText("$kgsl/devfreq/cur_freq")?.trim()?.toLongOrNull()
                ?: readText("$kgsl/gpuclk")?.trim()?.toLongOrNull()
        val maxFreqHz =
            readText("$kgsl/max_gpuclk")?.trim()?.toLongOrNull()
                ?: readText("$kgsl/devfreq/max_freq")?.trim()?.toLongOrNull()
        val tempC = readText("$kgsl/temp")?.trim()?.toDoubleOrNull()?.let { if (it > 1000) it / 1000.0 else it }
        return LiveGpu(model, busyPct, curFreqHz, maxFreqHz, tempC)
    }

    private fun gpuObj(): Obj {
        val live = collectLiveGpu()
        val kgsl = "/sys/class/kgsl/kgsl-3d0"
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val glEs = am?.deviceConfigurationInfo?.glEsVersion
        val pm = context.packageManager
        val vulkanVersion =
            pm.systemAvailableFeatures
                .firstOrNull { it.name == PackageManager.FEATURE_VULKAN_HARDWARE_VERSION }
                ?.version
                ?.let { v -> "${(v shr 22) and 0x3FF}.${(v shr 12) and 0x3FF}.${v and 0xFFF}" }
        val vulkanLevel =
            pm.systemAvailableFeatures
                .firstOrNull { it.name == PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL }
                ?.version
        val vulkanCompute =
            pm.systemAvailableFeatures
                .firstOrNull { it.name == PackageManager.FEATURE_VULKAN_HARDWARE_COMPUTE }
                ?.version

        val fields =
            mutableMapOf<String, Value>(
                "sysfsModel" to optStr(live.model),
                "busyPct" to optNum(live.busyPct?.let(::round1)),
                "curFreqMHz" to optNum(live.curFreqHz?.let { it / 1_000_000L }),
                "maxFreqMHz" to optNum(live.maxFreqHz?.let { it / 1_000_000L }),
                "minFreqMHz" to optNum(readText("$kgsl/min_gpuclk")?.trim()?.toLongOrNull()?.let { it / 1_000_000L }),
                "governor" to optStr(readText("$kgsl/devfreq/governor")?.trim()),
                "temp" to optNum(live.tempC?.let(::round1)),
                "glEsFeatureVersion" to optStr(glEs),
                "vulkanVersion" to optStr(vulkanVersion),
                "vulkanLevel" to optNum(vulkanLevel),
                "vulkanCompute" to optNum(vulkanCompute),
                "devKgslPresent" to bool(File("/dev/kgsl-3d0").exists()),
                "devMaliPresent" to bool(File("/dev/mali0").exists()),
            )
        fields.putAll(cachedEglGpu)
        gpuState?.invoke()?.let { fields["bellatrixGpu"] = Obj(it) }
        return Obj(fields)
    }

    private fun probeEglGpu(): Map<String, Value> =
        runCatching {
            val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            if (display == EGL14.EGL_NO_DISPLAY) return emptyMap()
            val version = IntArray(2)
            if (!EGL14.eglInitialize(display, version, 0, version, 1)) return emptyMap()
            val attribs =
                intArrayOf(
                    EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                    EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                    EGL14.EGL_RED_SIZE, 8,
                    EGL14.EGL_GREEN_SIZE, 8,
                    EGL14.EGL_BLUE_SIZE, 8,
                    EGL14.EGL_NONE,
                )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            if (!EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, numConfigs, 0) || numConfigs[0] <= 0) {
                EGL14.eglTerminate(display)
                return emptyMap()
            }
            val cfg = configs[0] ?: return emptyMap()
            val pbuffer = EGL14.eglCreatePbufferSurface(display, cfg, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
            val ctx = EGL14.eglCreateContext(display, cfg, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            if (ctx == EGL14.EGL_NO_CONTEXT || pbuffer == EGL14.EGL_NO_SURFACE) {
                EGL14.eglTerminate(display)
                return emptyMap()
            }
            val prevDisplay = EGL14.eglGetCurrentDisplay()
            val prevDraw = EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW)
            val prevRead = EGL14.eglGetCurrentSurface(EGL14.EGL_READ)
            val prevCtx = EGL14.eglGetCurrentContext()
            try {
                if (!EGL14.eglMakeCurrent(display, pbuffer, pbuffer, ctx)) return emptyMap()
                val renderer = GLES20.glGetString(GLES20.GL_RENDERER).orEmpty()
                val vendor = GLES20.glGetString(GLES20.GL_VENDOR).orEmpty()
                val glVersion = GLES20.glGetString(GLES20.GL_VERSION).orEmpty()
                val glsl = GLES20.glGetString(GLES20.GL_SHADING_LANGUAGE_VERSION).orEmpty()
                val extCount = GLES20.glGetString(GLES20.GL_EXTENSIONS).orEmpty().split(' ').count { it.isNotBlank() }
                mapOf<String, Value>(
                    "renderer" to optStr(renderer.ifBlank { null }),
                    "vendor" to optStr(vendor.ifBlank { null }),
                    "openGlVersion" to optStr(glVersion.ifBlank { null }),
                    "glslVersion" to optStr(glsl.ifBlank { null }),
                    "extensionsCount" to num(extCount),
                )
            } finally {
                if (prevDisplay != EGL14.EGL_NO_DISPLAY && prevCtx != EGL14.EGL_NO_CONTEXT) {
                    EGL14.eglMakeCurrent(prevDisplay, prevDraw, prevRead, prevCtx)
                } else {
                    EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                }
                EGL14.eglDestroySurface(display, pbuffer)
                EGL14.eglDestroyContext(display, ctx)
                EGL14.eglTerminate(display)
            }
        }.getOrDefault(emptyMap())

    // -------------------------------------------------------------------------
    // Memory & ZRAM
    // -------------------------------------------------------------------------

    private fun readMemInfoKb(): Map<String, Long> {
        val out = LinkedHashMap<String, Long>()
        for (line in readLines("/proc/meminfo")) {
            val idx = line.indexOf(':')
            if (idx < 0) continue
            val key = line.substring(0, idx).trim()
            val value = line.substring(idx + 1).trim().substringBefore(' ').toLongOrNull() ?: continue
            out[key] = value
        }
        return out
    }

    private fun memoryObj(): Obj {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(mi)
        val raw = readMemInfoKb()
        val totalKb = raw["MemTotal"] ?: (mi.totalMem / 1024L)
        val availKb = raw["MemAvailable"] ?: (mi.availMem / 1024L)
        val swapTotalKb = raw["SwapTotal"] ?: 0L
        val swapFreeKb = raw["SwapFree"] ?: 0L
        val zram =
            run {
                val base = "/sys/block/zram0"
                val disk = readText("$base/disksize")?.trim()?.toLongOrNull()
                val mm = readText("$base/mm_stat")?.trim()?.split(Regex("\\s+"))?.mapNotNull { it.toLongOrNull() }
                val algo = readText("$base/comp_algorithm")?.trim()
                if (disk == null && mm == null && algo == null) {
                    Null
                } else {
                    Obj(
                        mapOf(
                            "diskSizeBytes" to optNum(disk),
                            "origDataBytes" to optNum(mm?.getOrNull(0) ?: readText("$base/orig_data_size")?.trim()?.toLongOrNull()),
                            "comprDataBytes" to optNum(mm?.getOrNull(1) ?: readText("$base/compr_data_size")?.trim()?.toLongOrNull()),
                            "memUsedBytes" to optNum(mm?.getOrNull(2) ?: readText("$base/mem_used_total")?.trim()?.toLongOrNull()),
                            "algorithm" to optStr(algo),
                        ),
                    )
                }
            }
        val rt = Runtime.getRuntime()
        return Obj(
            mapOf(
                "totalBytes" to num(mi.totalMem.takeIf { it > 0 } ?: (totalKb * 1024L)),
                "availBytes" to num(mi.availMem.takeIf { it > 0 } ?: (availKb * 1024L)),
                "usedBytes" to num(((mi.totalMem - mi.availMem).takeIf { it >= 0 } ?: ((totalKb - availKb).coerceAtLeast(0L) * 1024L))),
                "thresholdBytes" to num(mi.threshold),
                "lowMemory" to bool(mi.lowMemory),
                "swapTotalBytes" to num(swapTotalKb * 1024L),
                "swapFreeBytes" to num(swapFreeKb * 1024L),
                "swapUsedBytes" to num((swapTotalKb - swapFreeKb).coerceAtLeast(0L) * 1024L),
                "buffersBytes" to num((raw["Buffers"] ?: 0L) * 1024L),
                "cachedBytes" to num((raw["Cached"] ?: 0L) * 1024L),
                "slabBytes" to num((raw["Slab"] ?: 0L) * 1024L),
                "sReclaimableBytes" to num((raw["SReclaimable"] ?: 0L) * 1024L),
                "sUnreclaimBytes" to num((raw["SUnreclaim"] ?: 0L) * 1024L),
                "shmemBytes" to num((raw["Shmem"] ?: 0L) * 1024L),
                "dirtyBytes" to num((raw["Dirty"] ?: 0L) * 1024L),
                "nativeHeapAllocatedBytes" to num(Debug.getNativeHeapAllocatedSize()),
                "jvmMaxBytes" to num(rt.maxMemory()),
                "jvmTotalBytes" to num(rt.totalMemory()),
                "jvmFreeBytes" to num(rt.freeMemory()),
                "zram" to zram,
                "meminfoKb" to Obj(raw.mapValues { (_, v) -> num(v) }),
            ),
        )
    }

    // -------------------------------------------------------------------------
    // Storage
    // -------------------------------------------------------------------------

    private fun storageObj(): Obj {
        fun statObj(path: File): Value =
            runCatching {
                val sf = StatFs(path.path)
                val total = sf.totalBytes
                val avail = sf.availableBytes
                val free = sf.freeBytes
                Obj(
                    mapOf(
                        "path" to str(path.path),
                        "totalBytes" to num(total),
                        "availBytes" to num(avail),
                        "freeBytes" to num(free),
                        "usedBytes" to num((total - avail).coerceAtLeast(0L)),
                        "blockSize" to num(sf.blockSizeLong),
                    ),
                )
            }.getOrDefault(Null)

        val statsManager =
            runCatching {
                val ssm = context.getSystemService(Context.STORAGE_STATS_SERVICE) as? StorageStatsManager
                if (ssm != null) {
                    val total = ssm.getTotalBytes(StorageManager.UUID_DEFAULT)
                    val free = ssm.getFreeBytes(StorageManager.UUID_DEFAULT)
                    Obj(
                        mapOf(
                            "totalBytes" to num(total),
                            "freeBytes" to num(free),
                            "usedBytes" to num((total - free).coerceAtLeast(0L)),
                        ),
                    )
                } else {
                    Null
                }
            }.getOrDefault(Null)

        val sm = context.getSystemService(Context.STORAGE_SERVICE) as? StorageManager
        val volumes =
            runCatching {
                sm?.storageVolumes?.map { v ->
                    Obj(
                        mapOf(
                            "description" to optStr(v.getDescription(context)),
                            "state" to str(v.state),
                            "primary" to bool(v.isPrimary),
                            "removable" to bool(v.isRemovable),
                            "emulated" to bool(v.isEmulated),
                            "uuid" to optStr(v.uuid),
                        ),
                    )
                }.orEmpty()
            }.getOrDefault(emptyList())

        return Obj(
            mapOf(
                "primary" to statsManager,
                "data" to statObj(Environment.getDataDirectory()),
                "system" to statObj(Environment.getRootDirectory()),
                "external" to statObj(Environment.getExternalStorageDirectory()),
                "cache" to statObj(context.cacheDir),
                "volumes" to Lst(volumes),
            ),
        )
    }

    // -------------------------------------------------------------------------
    // Battery & Power
    // -------------------------------------------------------------------------

    private fun collectLiveBattery(): LiveBattery {
        val manager = context.getSystemService(BatteryManager::class.java)
        val pm = context.getSystemService(PowerManager::class.java)
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val levelRaw = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = (intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100).takeIf { it > 0 } ?: 100
        val level = if (levelRaw >= 0) ((levelRaw * 100) / scale).coerceIn(0, 100) else 0
        val statusCode = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = statusCode == BatteryManager.BATTERY_STATUS_CHARGING
        val isFull = statusCode == BatteryManager.BATTERY_STATUS_FULL
        val pluggedCode = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val onBattery = pluggedCode == 0

        fun extra(name: String) = intent?.getIntExtra(name, -1)?.takeIf { it >= 0 }
        val healthCode = extra(BatteryManager.EXTRA_HEALTH)
        val health =
            when (healthCode) {
                BatteryManager.BATTERY_HEALTH_GOOD -> "good"
                BatteryManager.BATTERY_HEALTH_OVERHEAT -> "overheating"
                BatteryManager.BATTERY_HEALTH_DEAD -> "dead"
                BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "over voltage"
                BatteryManager.BATTERY_HEALTH_COLD -> "cold"
                BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "failing"
                else -> null
            }
        val sysfsHealth =
            when (healthCode) {
                BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
                BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Overheat"
                BatteryManager.BATTERY_HEALTH_DEAD -> "Dead"
                BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Over voltage"
                BatteryManager.BATTERY_HEALTH_COLD -> "Cold"
                BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "Unspecified failure"
                else -> "Unknown"
            }
        val plugged =
            when (pluggedCode) {
                BatteryManager.BATTERY_PLUGGED_AC -> "ac"
                BatteryManager.BATTERY_PLUGGED_USB -> "usb"
                BatteryManager.BATTERY_PLUGGED_WIRELESS -> "wireless"
                BatteryManager.BATTERY_PLUGGED_DOCK -> "dock"
                else -> null
            }
        val statusWord = if (isCharging || isFull) "charging" else if (plugged != null) "plugged in" else "on battery"
        val sysfsStatus =
            when (statusCode) {
                BatteryManager.BATTERY_STATUS_CHARGING -> "Charging"
                BatteryManager.BATTERY_STATUS_FULL -> "Full"
                BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "Not charging"
                else -> "Discharging"
            }

        fun property(id: Int) = manager?.getIntProperty(id)?.takeIf { it != Int.MIN_VALUE }
        fun milli(v: Int) = if (abs(v) < 20_000) v.toDouble() else v / 1000.0
        fun current(id: Int) =
            property(id)?.let(::milli)?.let { if ((isCharging && it < 0) || (onBattery && it > 0)) -it else it }?.roundToInt()

        val currentNow = current(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        val currentAvg = current(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE)
        val voltageV = extra(BatteryManager.EXTRA_VOLTAGE)?.takeIf { it > 0 }?.let { it / 1000.0 }
        val watts = if (currentNow != null && voltageV != null) round2((currentNow * voltageV) / 1000.0) else null
        val chargeCounterMah = property(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)?.takeIf { it > 0 }?.let(::milli)?.roundToInt()
        val energyCounterNwh = manager?.getLongProperty(BatteryManager.BATTERY_PROPERTY_ENERGY_COUNTER)?.takeIf { it > 0 && it != Long.MIN_VALUE }
        val chargeTimeS =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                manager?.computeChargeTimeRemaining()?.takeIf { it >= 0 }?.let { it / 1000L }
            } else {
                null
            }
        val maxCurrentMa = intent?.getIntExtra("max_charging_current", 0)?.takeIf { it > 0 && !onBattery }?.let { (it / 1000.0).roundToInt() }
        val maxVoltageV = intent?.getIntExtra("max_charging_voltage", 0)?.takeIf { it > 0 && !onBattery }?.let { Math.round(it / 100_000.0) / 10.0 }
        val tempC = extra(BatteryManager.EXTRA_TEMPERATURE)?.let { it / 10.0 }
        val cycles = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) extra(BatteryManager.EXTRA_CYCLE_COUNT) else null
        val present = intent?.getBooleanExtra(BatteryManager.EXTRA_PRESENT, true) ?: true

        return LiveBattery(
            level = level,
            scale = scale,
            charging = isCharging || isFull,
            statusWord = statusWord,
            sysfsStatus = sysfsStatus,
            plugged = plugged,
            health = health,
            sysfsHealth = sysfsHealth,
            technology = intent?.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY)?.takeIf { it.isNotBlank() },
            tempC = tempC,
            voltageV = voltageV,
            currentMa = currentNow,
            currentAvgMa = currentAvg,
            watts = watts,
            chargeCounterMah = chargeCounterMah,
            energyCounterNwh = energyCounterNwh,
            designCapacityMah = cachedDesignCapacityMah,
            cycles = cycles,
            chargeTimeS = chargeTimeS,
            maxCurrentMa = maxCurrentMa,
            maxVoltageV = maxVoltageV,
            present = present,
            powerSaveMode = pm?.isPowerSaveMode == true,
            doze = pm?.isDeviceIdleMode == true,
            interactive = pm?.isInteractive == true,
        )
    }

    private fun probeDesignCapacityMah(): Int? =
        runCatching {
            val cls = Class.forName("com.android.internal.os.PowerProfile")
            val inst = cls.getConstructor(Context::class.java).newInstance(context)
            val cap = cls.getMethod("getBatteryCapacity").invoke(inst) as? Double
            cap?.roundToInt()?.takeIf { it in 500..30_000 }
        }.getOrNull()

    // -------------------------------------------------------------------------
    // Thermal
    // -------------------------------------------------------------------------

    private fun readThermalStatus(): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return "unknown"
        val pm = context.getSystemService(PowerManager::class.java) ?: return "unknown"
        return when (pm.currentThermalStatus) {
            PowerManager.THERMAL_STATUS_NONE -> "none"
            PowerManager.THERMAL_STATUS_LIGHT -> "light"
            PowerManager.THERMAL_STATUS_MODERATE -> "moderate"
            PowerManager.THERMAL_STATUS_SEVERE -> "severe"
            PowerManager.THERMAL_STATUS_CRITICAL -> "critical"
            PowerManager.THERMAL_STATUS_EMERGENCY -> "emergency"
            PowerManager.THERMAL_STATUS_SHUTDOWN -> "shutdown"
            else -> "unknown"
        }
    }

    private fun readThermalHeadroom(forecastSeconds: Int): Double? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val pm = context.getSystemService(PowerManager::class.java) ?: return null
        return runCatching { pm.getThermalHeadroom(forecastSeconds).toDouble().takeIf { !it.isNaN() && it >= 0.0 } }.getOrNull()
    }

    private fun readThermalZones(): List<LiveThermalZone> {
        val zones = ArrayList<LiveThermalZone>()
        val root = File("/sys/class/thermal")
        val dirs = runCatching { root.listFiles { f -> f.isDirectory && f.name.startsWith("thermal_zone") } }.getOrNull().orEmpty()
        for (dir in dirs.sortedBy { it.name.removePrefix("thermal_zone").toIntOrNull() ?: Int.MAX_VALUE }) {
            val type = readText("${dir.path}/type")?.trim()?.takeIf { it.isNotBlank() } ?: continue
            val rawTemp = readText("${dir.path}/temp")?.trim()?.toDoubleOrNull() ?: continue
            val tempC =
                when {
                    abs(rawTemp) > 1000.0 -> rawTemp / 1000.0
                    abs(rawTemp) > 150.0 -> rawTemp / 10.0
                    else -> rawTemp
                }
            if (tempC in -40.0..150.0) {
                zones += LiveThermalZone(dir.name.removePrefix("thermal_zone").toIntOrNull() ?: zones.size, type, tempC)
            }
        }
        // Always include battery temperature if host thermal_zone list was blocked by SELinux or lacked it
        if (zones.none { it.type.contains("batt", ignoreCase = true) }) {
            val batTemp =
                context
                    .registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                    ?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1)
                    ?.takeIf { it > 0 }
                    ?.let { it / 10.0 }
            if (batTemp != null) zones += LiveThermalZone(zones.size, "battery", batTemp)
        }
        return zones
    }

    private fun thermalObj(): Obj {
        val zones = readThermalZones()
        val pm = context.getSystemService(PowerManager::class.java)
        val rawStatus = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) pm?.currentThermalStatus else null
        return Obj(
            mapOf(
                "status" to str(readThermalStatus()),
                "statusCode" to optNum(rawStatus),
                "headroom1s" to optNum(readThermalHeadroom(1)?.let(::round2)),
                "headroom5s" to optNum(readThermalHeadroom(5)?.let(::round2)),
                "headroom10s" to optNum(readThermalHeadroom(10)?.let(::round2)),
                "zones" to
                    Lst(
                        zones.map { z ->
                            Obj(mapOf("id" to num(z.index), "type" to str(z.type), "temp" to num(round1(z.tempC))))
                        },
                    ),
            ),
        )
    }

    // -------------------------------------------------------------------------
    // Network & Connectivity
    // -------------------------------------------------------------------------

    private fun activeTransportName(): String {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return "none"
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return "none"
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) -> "bluetooth"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"
            else -> "other"
        }
    }

    private fun readLiveNetIfaces(): List<LiveNetIface> {
        val totRxB = TrafficStats.getTotalRxBytes().takeIf { it != TrafficStats.UNSUPPORTED.toLong() } ?: 0L
        val totTxB = TrafficStats.getTotalTxBytes().takeIf { it != TrafficStats.UNSUPPORTED.toLong() } ?: 0L
        val totRxP = TrafficStats.getTotalRxPackets().takeIf { it != TrafficStats.UNSUPPORTED.toLong() } ?: 0L
        val totTxP = TrafficStats.getTotalTxPackets().takeIf { it != TrafficStats.UNSUPPORTED.toLong() } ?: 0L
        val mobRxB = TrafficStats.getMobileRxBytes().takeIf { it != TrafficStats.UNSUPPORTED.toLong() } ?: 0L
        val mobTxB = TrafficStats.getMobileTxBytes().takeIf { it != TrafficStats.UNSUPPORTED.toLong() } ?: 0L
        val mobRxP = TrafficStats.getMobileRxPackets().takeIf { it != TrafficStats.UNSUPPORTED.toLong() } ?: 0L
        val mobTxP = TrafficStats.getMobileTxPackets().takeIf { it != TrafficStats.UNSUPPORTED.toLong() } ?: 0L

        val wifiRxB = (totRxB - mobRxB).coerceAtLeast(0L)
        val wifiTxB = (totTxB - mobTxB).coerceAtLeast(0L)
        val wifiRxP = (totRxP - mobRxP).coerceAtLeast(0L)
        val wifiTxP = (totTxP - mobTxP).coerceAtLeast(0L)

        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val activeNet = cm?.activeNetwork
        val caps = activeNet?.let { cm.getNetworkCapabilities(it) }
        val lp = activeNet?.let { cm.getLinkProperties(it) }
        val activeIface = lp?.interfaceName?.takeIf { it.isNotBlank() }
        val isWifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val isCell = caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
        val mtu = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) (lp?.mtu?.takeIf { it > 0 } ?: 1500) else 1500
        val downMbps = caps?.linkDownstreamBandwidthKbps?.let { (it / 1000).coerceAtLeast(0) } ?: 0

        val wifiName = if (isWifi && activeIface != null) activeIface else "wlan0"
        val cellName = if (isCell && activeIface != null) activeIface else "rmnet0"

        val out = ArrayList<LiveNetIface>()
        out += LiveNetIface(
            name = wifiName,
            rxBytes = wifiRxB,
            txBytes = wifiTxB,
            rxPackets = wifiRxP,
            txPackets = wifiTxP,
            operState = if (isWifi || wifiRxB > 0 || wifiTxB > 0) "up" else "down",
            mtu = mtu,
            linkMbps = if (isWifi) downMbps else 0,
            isWireless = true,
        )
        if (cellName != wifiName && (isCell || mobRxB > 0 || mobTxB > 0)) {
            out += LiveNetIface(
                name = cellName,
                rxBytes = mobRxB,
                txBytes = mobTxB,
                rxPackets = mobRxP,
                txPackets = mobTxP,
                operState = if (isCell) "up" else "down",
                mtu = mtu,
                linkMbps = if (isCell) downMbps else 0,
                isWireless = true,
            )
        }
        out += LiveNetIface(
            name = "lo",
            rxBytes = 0L,
            txBytes = 0L,
            rxPackets = 0L,
            txPackets = 0L,
            operState = "unknown",
            mtu = 65536,
            linkMbps = 0,
            isWireless = false,
        )
        return out
    }

    @Suppress("DEPRECATION")
    private fun networkObj(): Obj {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val activeNet = cm?.activeNetwork
        val caps = activeNet?.let { cm.getNetworkCapabilities(it) }
        val lp = activeNet?.let { cm.getLinkProperties(it) }

        val transports = ArrayList<String>()
        if (caps != null) {
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) transports += "wifi"
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) transports += "cellular"
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) transports += "ethernet"
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH)) transports += "bluetooth"
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) transports += "vpn"
        }

        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val wifiObj =
            runCatching {
                val info: WifiInfo? = wm?.connectionInfo
                if (info == null || info.networkId == -1 && info.rssi <= -127) {
                    Null
                } else {
                    val freq = info.frequency
                    val standard =
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            when (info.wifiStandard) {
                                1 -> "802.11a/b/g"
                                4 -> "Wi-Fi 4 (802.11n)"
                                5 -> "Wi-Fi 5 (802.11ac)"
                                6 -> "Wi-Fi 6 (802.11ax)"
                                7 -> "Wi-Fi 6E"
                                8 -> "Wi-Fi 7 (802.11be)"
                                else -> null
                            }
                        } else {
                            null
                        }
                    Obj(
                        mapOf(
                            "ssid" to optStr(info.ssid?.trim('"')?.takeIf { it.isNotBlank() && it != "<unknown ssid>" }),
                            "bssid" to optStr(info.bssid?.takeIf { it != "02:00:00:00:00:00" }),
                            "rssiDbm" to num(info.rssi),
                            "linkSpeedMbps" to num(info.linkSpeed),
                            "txLinkSpeedMbps" to (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) optNum(info.txLinkSpeedMbps.takeIf { it > 0 }) else Null),
                            "rxLinkSpeedMbps" to (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) optNum(info.rxLinkSpeedMbps.takeIf { it > 0 }) else Null),
                            "frequencyMHz" to optNum(freq.takeIf { it > 0 }),
                            "channel" to optNum(wifiChannel(freq)),
                            "standard" to optStr(standard),
                        ),
                    )
                }
            }.getOrDefault(Null)

        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        val cellObj =
            runCatching {
                if (tm == null) {
                    Null
                } else {
                    val netType =
                        runCatching {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) tm.dataNetworkType else tm.networkType
                        }.getOrNull()
                    Obj(
                        mapOf(
                            "operator" to optStr(tm.networkOperatorName?.takeIf { it.isNotBlank() }),
                            "simOperator" to optStr(tm.simOperatorName?.takeIf { it.isNotBlank() }),
                            "simCountry" to optStr(tm.simCountryIso?.takeIf { it.isNotBlank() }),
                            "networkType" to optStr(netType?.let(::telephonyNetworkName)),
                            "phoneType" to
                                str(
                                    when (tm.phoneType) {
                                        TelephonyManager.PHONE_TYPE_GSM -> "gsm"
                                        TelephonyManager.PHONE_TYPE_CDMA -> "cdma"
                                        TelephonyManager.PHONE_TYPE_SIP -> "sip"
                                        else -> "none"
                                    },
                                ),
                            "simState" to
                                str(
                                    when (tm.simState) {
                                        TelephonyManager.SIM_STATE_READY -> "ready"
                                        TelephonyManager.SIM_STATE_ABSENT -> "absent"
                                        TelephonyManager.SIM_STATE_PIN_REQUIRED -> "pin_required"
                                        TelephonyManager.SIM_STATE_PUK_REQUIRED -> "puk_required"
                                        TelephonyManager.SIM_STATE_NETWORK_LOCKED -> "network_locked"
                                        else -> "unknown"
                                    },
                                ),
                        ),
                    )
                }
            }.getOrDefault(Null)

        val addrs = lp?.linkAddresses?.map { it.address?.hostAddress.orEmpty() }?.filter { it.isNotBlank() }.orEmpty()
        val dns = lp?.dnsServers?.mapNotNull { it.hostAddress }.orEmpty()
        val sysIfaces =
            runCatching {
                NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().map { nif ->
                    Obj(
                        mapOf(
                            "name" to str(nif.name),
                            "up" to bool(runCatching { nif.isUp }.getOrDefault(false)),
                            "loopback" to bool(runCatching { nif.isLoopback }.getOrDefault(false)),
                            "mtu" to optNum(runCatching { nif.mtu }.getOrNull()),
                            "addresses" to Lst(nif.inetAddresses.toList().mapNotNull { it.hostAddress?.let(::str) }),
                        ),
                    )
                }
            }.getOrDefault(emptyList())

        val liveIfaces = readLiveNetIfaces()
        return Obj(
            mapOf(
                "connected" to bool(caps != null),
                "transport" to str(activeTransportName()),
                "transports" to Lst(transports.map(::str)),
                "interface" to optStr(lp?.interfaceName),
                "mtu" to (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) optNum(lp?.mtu?.takeIf { it > 0 }) else Null),
                "downstreamKbps" to optNum(caps?.linkDownstreamBandwidthKbps),
                "upstreamKbps" to optNum(caps?.linkUpstreamBandwidthKbps),
                "metered" to bool(caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == false),
                "validated" to bool(caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true),
                "addresses" to Lst(addrs.map(::str)),
                "dns" to Lst(dns.map(::str)),
                "wifi" to wifiObj,
                "cellular" to cellObj,
                "traffic" to
                    Lst(
                        liveIfaces.map { i ->
                            Obj(
                                mapOf(
                                    "name" to str(i.name),
                                    "rxBytes" to num(i.rxBytes),
                                    "txBytes" to num(i.txBytes),
                                    "rxPackets" to num(i.rxPackets),
                                    "txPackets" to num(i.txPackets),
                                    "state" to str(i.operState),
                                    "mtu" to num(i.mtu),
                                    "speedMbps" to num(i.linkMbps),
                                ),
                            )
                        },
                    ),
                "systemInterfaces" to Lst(sysIfaces),
            ),
        )
    }

    // -------------------------------------------------------------------------
    // Display
    // -------------------------------------------------------------------------

    @Suppress("DEPRECATION")
    private fun displayObj(): Obj {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        val display = wm?.defaultDisplay
        val real = DisplayMetrics()
        display?.getRealMetrics(real)
        val diagIn =
            if (real.xdpi > 0f && real.ydpi > 0f) {
                round2(hypot(real.widthPixels / real.xdpi.toDouble(), real.heightPixels / real.ydpi.toDouble()))
            } else {
                null
            }
        val ppi =
            if (diagIn != null && diagIn > 0.0) {
                round1(hypot(real.widthPixels.toDouble(), real.heightPixels.toDouble()) / diagIn)
            } else {
                real.densityDpi.toDouble()
            }
        val hdr = display?.hdrCapabilities
        val hdrTypes =
            hdr?.supportedHdrTypes?.map {
                when (it) {
                    Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION -> "Dolby Vision"
                    Display.HdrCapabilities.HDR_TYPE_HDR10 -> "HDR10"
                    Display.HdrCapabilities.HDR_TYPE_HLG -> "HLG"
                    Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS -> "HDR10+"
                    else -> "HDR($it)"
                }
            }.orEmpty()
        val modes =
            display?.supportedModes?.map { m ->
                Obj(
                    mapOf(
                        "id" to num(m.modeId),
                        "width" to num(m.physicalWidth),
                        "height" to num(m.physicalHeight),
                        "refreshRate" to num(round1(m.refreshRate.toDouble())),
                    ),
                )
            }.orEmpty()
        val rotationDeg =
            when (display?.rotation) {
                Surface.ROTATION_90 -> 90
                Surface.ROTATION_180 -> 180
                Surface.ROTATION_270 -> 270
                else -> 0
            }
        return Obj(
            mapOf(
                "widthPx" to num(real.widthPixels),
                "heightPx" to num(real.heightPixels),
                "density" to num(round2(real.density.toDouble())),
                "densityDpi" to num(real.densityDpi),
                "xdpi" to num(round1(real.xdpi.toDouble())),
                "ydpi" to num(round1(real.ydpi.toDouble())),
                "diagonalInches" to optNum(diagIn),
                "ppi" to optNum(ppi),
                "refreshRateHz" to optNum(display?.refreshRate?.let { round1(it.toDouble()) }),
                "rotationDeg" to num(rotationDeg),
                "wideColorGamut" to bool(display?.isWideColorGamut == true),
                "hdrTypes" to Lst(hdrTypes.map(::str)),
                "hdrMaxLuminance" to optNum(hdr?.desiredMaxLuminance?.takeIf { it > 0f }?.let { round1(it.toDouble()) }),
                "hdrMaxAvgLuminance" to optNum(hdr?.desiredMaxAverageLuminance?.takeIf { it > 0f }?.let { round1(it.toDouble()) }),
                "hdrMinLuminance" to optNum(hdr?.desiredMinLuminance?.takeIf { it >= 0f }?.let { round2(it.toDouble()) }),
                "supportedModes" to Lst(modes),
            ),
        )
    }

    // -------------------------------------------------------------------------
    // System / OS / Security / Widevine
    // -------------------------------------------------------------------------

    private fun systemObj(): Obj {
        val uptimeS = SystemClock.elapsedRealtime() / 1000.0
        val awakeS = SystemClock.uptimeMillis() / 1000.0
        val pm = context.packageManager
        val features =
            mapOf(
                "vulkan" to pm.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION),
                "nfc" to pm.hasSystemFeature(PackageManager.FEATURE_NFC),
                "bluetooth" to pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH),
                "ble" to pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE),
                "fingerprint" to pm.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT),
                "usbHost" to pm.hasSystemFeature(PackageManager.FEATURE_USB_HOST),
                "wifiDirect" to pm.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT),
                "cameraAny" to pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY),
                "gps" to pm.hasSystemFeature(PackageManager.FEATURE_LOCATION_GPS),
                "telephony" to pm.hasSystemFeature(PackageManager.FEATURE_TELEPHONY),
                "audioLowLatency" to pm.hasSystemFeature(PackageManager.FEATURE_AUDIO_LOW_LATENCY),
                "audioPro" to pm.hasSystemFeature(PackageManager.FEATURE_AUDIO_PRO),
            )
        val selinux =
            readText("/sys/fs/selinux/enforce")?.trim()?.let { if (it == "1") "Enforcing" else if (it == "0") "Permissive" else it }
                ?: runCatching {
                    val cls = Class.forName("android.os.SELinux")
                    val enforced = cls.getMethod("isSELinuxEnforced").invoke(null) as? Boolean
                    if (enforced == true) "Enforcing" else if (enforced == false) "Permissive" else null
                }.getOrNull()
        val kernelFull = readText("/proc/version")?.trim() ?: System.getProperty("os.version")
        return Obj(
            mapOf(
                "manufacturer" to str(Build.MANUFACTURER),
                "brand" to str(Build.BRAND),
                "model" to str(Build.MODEL),
                "device" to str(Build.DEVICE),
                "product" to str(Build.PRODUCT),
                "hardware" to str(Build.HARDWARE),
                "board" to str(Build.BOARD),
                "bootloader" to str(Build.BOOTLOADER),
                "fingerprint" to str(Build.FINGERPRINT),
                "display" to str(Build.DISPLAY),
                "buildId" to str(Build.ID),
                "tags" to str(Build.TAGS),
                "type" to str(Build.TYPE),
                "androidVersion" to str(Build.VERSION.RELEASE),
                "sdkInt" to num(Build.VERSION.SDK_INT),
                "codename" to str(Build.VERSION.CODENAME),
                "incremental" to str(Build.VERSION.INCREMENTAL),
                "securityPatch" to str(Build.VERSION.SECURITY_PATCH),
                "kernelVersion" to str(System.getProperty("os.version") ?: "unknown"),
                "kernelFull" to optStr(kernelFull),
                "uptimeSeconds" to num(round2(uptimeS)),
                "awakeSeconds" to num(round2(awakeS)),
                "deepSleepSeconds" to num(round2((uptimeS - awakeS).coerceAtLeast(0.0))),
                "selinux" to optStr(selinux),
                "trebleEnabled" to optStr(cachedSystemProps["ro.treble.enabled"]),
                "vndkVersion" to optStr(cachedSystemProps["ro.vndk.version"]),
                "verifiedBootState" to optStr(cachedSystemProps["ro.boot.verifiedbootstate"]),
                "flashLocked" to optStr(cachedSystemProps["ro.boot.flash.locked"]),
                "vbmetaState" to optStr(cachedSystemProps["ro.boot.vbmeta.device_state"]),
                "widevine" to Obj(cachedWidevine),
                "features" to Obj(features.mapValues { (_, v) -> bool(v) }),
                "javaVm" to optStr(System.getProperty("java.vm.version")),
            ),
        )
    }

    private fun probeWidevine(): Map<String, Value> =
        runCatching {
            val uuid = UUID(-0x121074568629b532L, -0x5c37d8232ae2de13L)
            if (!MediaDrm.isCryptoSchemeSupported(uuid)) return emptyMap()
            val drm = MediaDrm(uuid)
            try {
                mapOf<String, Value>(
                    "securityLevel" to optStr(runCatching { drm.getPropertyString("securityLevel") }.getOrNull()),
                    "vendor" to optStr(runCatching { drm.getPropertyString(MediaDrm.PROPERTY_VENDOR) }.getOrNull()),
                    "version" to optStr(runCatching { drm.getPropertyString(MediaDrm.PROPERTY_VERSION) }.getOrNull()),
                    "description" to optStr(runCatching { drm.getPropertyString(MediaDrm.PROPERTY_DESCRIPTION) }.getOrNull()),
                    "systemId" to optStr(runCatching { drm.getPropertyString("systemId") }.getOrNull()),
                    "algorithms" to optStr(runCatching { drm.getPropertyString(MediaDrm.PROPERTY_ALGORITHMS) }.getOrNull()),
                )
            } finally {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    runCatching { drm.close() }
                } else {
                    @Suppress("DEPRECATION")
                    runCatching { drm.release() }
                }
            }
        }.getOrDefault(emptyMap())

    private fun probeSystemProps(): Map<String, String> {
        val keys =
            listOf(
                "ro.soc.manufacturer",
                "ro.soc.model",
                "ro.board.platform",
                "ro.hardware.chipname",
                "ro.treble.enabled",
                "ro.vndk.version",
                "ro.boot.verifiedbootstate",
                "ro.boot.flash.locked",
                "ro.boot.vbmeta.device_state",
            )
        val out = LinkedHashMap<String, String>()
        runCatching {
            val cls = Class.forName("android.os.SystemProperties")
            val get = cls.getMethod("get", String::class.java, String::class.java)
            for (k in keys) {
                val v = (get.invoke(null, k, "") as? String)?.trim().orEmpty()
                if (v.isNotEmpty()) out[k] = v
            }
        }
        return out
    }

    // -------------------------------------------------------------------------
    // Sensors, Cameras, Audio, Codecs
    // -------------------------------------------------------------------------

    private fun sensorsLst(): Lst {
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return Lst(emptyList())
        val list =
            sm.getSensorList(Sensor.TYPE_ALL).map { s ->
                Obj(
                    mapOf(
                        "name" to str(s.name),
                        "vendor" to str(s.vendor),
                        "type" to num(s.type),
                        "stringType" to optStr(s.stringType),
                        "version" to num(s.version),
                        "maxRange" to num(round2(s.maximumRange.toDouble())),
                        "resolution" to num(s.resolution.toDouble()),
                        "powerMa" to num(round2(s.power.toDouble())),
                        "minDelayUs" to num(s.minDelay),
                        "maxDelayUs" to num(s.maxDelay),
                        "wakeUp" to bool(s.isWakeUpSensor),
                        "dynamic" to bool(s.isDynamicSensor),
                    ),
                )
            }
        return Lst(list)
    }

    private fun camerasLst(): Lst {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return Lst(emptyList())
        val list =
            runCatching {
                cm.cameraIdList.map { id ->
                    val cc = cm.getCameraCharacteristics(id)
                    val facing =
                        when (cc.get(CameraCharacteristics.LENS_FACING)) {
                            CameraCharacteristics.LENS_FACING_BACK -> "back"
                            CameraCharacteristics.LENS_FACING_FRONT -> "front"
                            CameraCharacteristics.LENS_FACING_EXTERNAL -> "external"
                            else -> "unknown"
                        }
                    val level =
                        when (cc.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)) {
                            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
                            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
                            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
                            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
                            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"
                            else -> "UNKNOWN"
                        }
                    val px = cc.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
                    val mp = px?.let { round1((it.width.toLong() * it.height.toLong()) / 1_000_000.0) }
                    val sz = cc.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
                    val focals = cc.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.map { num(round2(it.toDouble())) }.orEmpty()
                    val apertures = cc.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.map { num(round2(it.toDouble())) }.orEmpty()
                    Obj(
                        mapOf(
                            "id" to str(id),
                            "facing" to str(facing),
                            "hardwareLevel" to str(level),
                            "megapixels" to optNum(mp),
                            "pixelArray" to optStr(px?.let { "${it.width}x${it.height}" }),
                            "sensorSizeMm" to optStr(sz?.let { String.format(Locale.ROOT, "%.2fx%.2f", it.width, it.height) }),
                            "focalLengths" to Lst(focals),
                            "apertures" to Lst(apertures),
                            "flash" to bool(cc.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true),
                        ),
                    )
                }
            }.getOrDefault(emptyList())
        return Lst(list)
    }

    private fun audioObj(): Obj {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val devices =
            runCatching {
                am?.getDevices(AudioManager.GET_DEVICES_ALL)?.map { d ->
                    Obj(
                        mapOf(
                            "name" to optStr(d.productName?.toString()?.takeIf { it.isNotBlank() }),
                            "type" to str(audioDeviceType(d.type)),
                            "isSource" to bool(d.isSource),
                            "isSink" to bool(d.isSink),
                            "sampleRates" to Lst(d.sampleRates.map(::num)),
                            "channelCounts" to Lst(d.channelCounts.map(::num)),
                        ),
                    )
                }.orEmpty()
            }.getOrDefault(emptyList())
        return Obj(
            mapOf(
                "outputSampleRate" to optNum(am?.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull()),
                "framesPerBuffer" to optNum(am?.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull()),
                "musicActive" to bool(am?.isMusicActive == true),
                "speakerphoneOn" to bool(am?.isSpeakerphoneOn == true),
                "devices" to Lst(devices),
            ),
        )
    }

    private fun codecsObj(): Obj {
        val decoders = ArrayList<Value>()
        val encoders = ArrayList<Value>()
        runCatching {
            for (info in MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos) {
                val isHw =
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        info.isHardwareAccelerated
                    } else {
                        !info.name.startsWith("OMX.google.", ignoreCase = true) && !info.name.startsWith("c2.android.", ignoreCase = true)
                    }
                val entry =
                    Obj(
                        mapOf(
                            "name" to str(info.name),
                            "hardware" to bool(isHw),
                            "types" to Lst(info.supportedTypes.map(::str)),
                        ),
                    )
                if (info.isEncoder) encoders += entry else decoders += entry
            }
        }
        return Obj(
            mapOf(
                "decodersCount" to num(decoders.size),
                "encodersCount" to num(encoders.size),
                "decoders" to Lst(decoders),
                "encoders" to Lst(encoders),
            ),
        )
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private fun readText(path: String): String? = runCatching { File(path).readText() }.getOrNull()

    private fun readLines(path: String): List<String> = runCatching { File(path).readLines() }.getOrDefault(emptyList())

    private fun decodeArmCore(
        implementer: String?,
        part: String?,
    ): String? {
        val impl = implementer?.lowercase(Locale.ROOT) ?: return null
        val p = part?.lowercase(Locale.ROOT) ?: return null
        return when (impl) {
            "0x41" ->
                when (p) {
                    "0xd03" -> "Cortex-A53"
                    "0xd04" -> "Cortex-A35"
                    "0xd05" -> "Cortex-A55"
                    "0xd07" -> "Cortex-A57"
                    "0xd08" -> "Cortex-A72"
                    "0xd09" -> "Cortex-A73"
                    "0xd0a" -> "Cortex-A75"
                    "0xd0b" -> "Cortex-A76"
                    "0xd0c" -> "Neoverse N1"
                    "0xd0d" -> "Cortex-A77"
                    "0xd41" -> "Cortex-A78"
                    "0xd44" -> "Cortex-X1"
                    "0xd46" -> "Cortex-A510"
                    "0xd47" -> "Cortex-A710"
                    "0xd48" -> "Cortex-X2"
                    "0xd4d" -> "Cortex-A715"
                    "0xd4e" -> "Cortex-X3"
                    "0xd80" -> "Cortex-A520"
                    "0xd81" -> "Cortex-A720"
                    "0xd82" -> "Cortex-X4"
                    else -> null
                }
            "0x51" ->
                when (p) {
                    "0x201" -> "Kryo Silver"
                    "0x205" -> "Kryo Gold"
                    "0x800" -> "Kryo 260/280 Gold"
                    "0x801" -> "Kryo 260/280 Silver"
                    "0x802" -> "Kryo 385 Gold"
                    "0x803" -> "Kryo 385 Silver"
                    "0x804" -> "Kryo 485 Gold"
                    "0x805" -> "Kryo 485 Silver"
                    else -> null
                }
            else -> null
        }
    }

    private fun wifiChannel(freqMHz: Int): Int? =
        when {
            freqMHz in 2412..2472 -> (freqMHz - 2407) / 5
            freqMHz == 2484 -> 14
            freqMHz in 5170..5835 -> (freqMHz - 5000) / 5
            freqMHz in 5955..7115 -> (freqMHz - 5950) / 5
            else -> null
        }

    private fun telephonyNetworkName(type: Int): String =
        when (type) {
            TelephonyManager.NETWORK_TYPE_GPRS -> "GPRS (2G)"
            TelephonyManager.NETWORK_TYPE_EDGE -> "EDGE (2G)"
            TelephonyManager.NETWORK_TYPE_UMTS -> "UMTS (3G)"
            TelephonyManager.NETWORK_TYPE_HSDPA -> "HSDPA (3G)"
            TelephonyManager.NETWORK_TYPE_HSUPA -> "HSUPA (3G)"
            TelephonyManager.NETWORK_TYPE_HSPA -> "HSPA (3G)"
            TelephonyManager.NETWORK_TYPE_HSPAP -> "HSPA+ (3G)"
            TelephonyManager.NETWORK_TYPE_LTE -> "LTE (4G)"
            TelephonyManager.NETWORK_TYPE_NR -> "NR (5G)"
            TelephonyManager.NETWORK_TYPE_IWLAN -> "IWLAN"
            else -> "unknown"
        }

    private fun audioDeviceType(type: Int): String =
        when (type) {
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "earpiece"
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "speaker"
            AudioDeviceInfo.TYPE_BUILTIN_MIC -> "mic"
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> "wired_headset"
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "wired_headphones"
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "bluetooth_a2dp"
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "bluetooth_sco"
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> "usb"
            AudioDeviceInfo.TYPE_HDMI -> "hdmi"
            AudioDeviceInfo.TYPE_TELEPHONY -> "telephony"
            else -> "type_$type"
        }

    private fun str(v: String) = Str(v)
    private fun optStr(v: String?) = v?.let(::Str) ?: Null
    private fun num(v: Number) = Num(v.toDouble())
    private fun optNum(v: Number?) = v?.let { Num(it.toDouble()) } ?: Null
    private fun round1(v: Double) = Math.round(v * 10.0) / 10.0
    private fun round2(v: Double) = Math.round(v * 100.0) / 100.0
}
