package com.bellatrixos.linux

import android.os.Build
import android.os.SystemClock
import java.io.File
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.exp

/**
 * Android's SELinux policy hides several /proc files and /sys/class trees from apps
 * (stat, uptime, loadavg, net/dev, power_supply, thermal, hwmon, kgsl, ...), which
 * tools like btop require. For each unreadable /proc file we bind a live stand-in
 * over it, and when [sysDir] / [deviceInfo] are provided we populate standard
 * Linux /sys/class entries and `/run/user/0/bellatrix/{sysinfo.json,net_dev}` from
 * real Android APIs and readable host sysfs nodes.
 */
class ProcShim(
    private val dir: File,
    private val sysDir: File? = null,
    private val runtimeDir: File? = null,
    private val deviceInfo: DeviceInfo? = null,
) {
    private val cpus = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
    private val startMs = SystemClock.elapsedRealtime()
    private val kernel = System.getProperty("os.version") ?: "unknown"
    private val hostKernelFull =
        runCatching { File("/proc/version").readText().trim() }.getOrNull()?.takeIf { it.isNotBlank() }

    /** Names of the /proc files we can't read directly. */
    private val hidden: Set<String> by lazy {
        listOf("stat", "uptime", "loadavg", "version", "vmstat").filterNot { readable("/proc/$it") }.toSet()
    }

    /** Optional /proc/net/dev bind when SELinux blocks reading it but the path exists. */
    private val netDevHidden: Boolean by lazy {
        deviceInfo != null && !readable("/proc/net/dev") && runCatching { File("/proc/net/dev").exists() }.getOrDefault(false)
    }

    /** Guest path -> host stand-in, only for files we can't read directly. */
    val binds: Map<String, File> by lazy {
        dir.mkdirs()
        write("version") {
            hostKernelFull?.plus("\n")
                ?: "Linux version $kernel (Android ${Build.VERSION.RELEASE} / ${Build.ID}) #1 SMP PREEMPT\n"
        }
        write("loadavg") { "0.00 0.00 0.00 1/1 1\n" }
        write("vmstat") { "pgpgin 0\npgpgout 0\npswpin 0\npswpout 0\n" }
        update()
        val out = LinkedHashMap<String, File>()
        for (name in hidden) out["/proc/$name"] = File(dir, name)
        if (netDevHidden) out["/proc/net/dev"] = File(dir, "net_dev")
        out
    }

    // Monotonic tick accumulators (centiseconds / USER_HZ = 100) for /proc/stat
    private var lastUpdateMs = startMs
    private val accUser = LongArray(cpus)
    private val accSystem = LongArray(cpus)
    private val accIdle = LongArray(cpus)
    private var lastOwnUser = 0L
    private var lastOwnSys = 0L

    // EWMA load averages (1m, 5m, 15m)
    private var load1 = 0.0
    private var load5 = 0.0
    private var load15 = 0.0

    // Monotonic vmstat baseline
    private var pgpgin = 0L
    private var pgpgout = 0L
    private var pswpin = 0L
    private var pswpout = 0L
    private var lastSwapUsedKb = -1L

    private var started = false
    private val lock = Object()

    /** Only kept current while something can show it. */
    private var active = true

    fun start() {
        if (started || (binds.isEmpty() && sysDir == null && runtimeDir == null)) return
        started = true
        thread(name = "proc-shim", isDaemon = true) {
            while (true) {
                synchronized(lock) { while (!active) lock.wait() }
                runCatching { update() }
                Thread.sleep(1000)
            }
        }
    }

    fun setActive(on: Boolean) =
        synchronized(lock) {
            active = on
            lock.notify()
        }

    private fun readable(path: String) = runCatching { File(path).inputStream().use { it.read() } }.isSuccess

    private fun update() {
        val nowMs = SystemClock.elapsedRealtime()
        val dtMs = (nowMs - lastUpdateMs).coerceAtLeast(1L)
        lastUpdateMs = nowMs
        val dtTicks = (dtMs / 10.0).coerceAtLeast(1.0)
        val uptimeS = nowMs / 1000.0

        val snap = runCatching { deviceInfo?.liveSnapshot() }.getOrNull()
        val (ownUser, ownSys) = ownCpuTicks()
        val dOwnUser = (ownUser - lastOwnUser).coerceAtLeast(0L)
        val dOwnSys = (ownSys - lastOwnSys).coerceAtLeast(0L)
        lastOwnUser = ownUser
        lastOwnSys = ownSys

        // Per-core utilization from real cpufreq time_in_state policy deltas when available
        val coreUsagePct = DoubleArray(cpus) { -1.0 }
        if (snap != null) {
            for ((affected, pct) in snap.cpu.policyUsages) {
                for (cpu in affected) {
                    if (cpu in 0 until cpus) coreUsagePct[cpu] = pct
                }
            }
        }

        val hasRealPolicy = coreUsagePct.any { it >= 0.0 }
        for (i in 0 until cpus) {
            if (hasRealPolicy) {
                val pct = if (coreUsagePct[i] >= 0.0) coreUsagePct[i] else (snap?.cpu?.totalUsagePct ?: 0.0)
                val busyTicks = (dtTicks * (pct / 100.0)).coerceIn(0.0, dtTicks)
                // Split busy ticks roughly 72% user / 28% kernel (typical Android workload mix)
                val u = (busyTicks * 0.72).toLong()
                val s = (busyTicks - u).toLong().coerceAtLeast(0L)
                val id = (dtTicks.toLong() - u - s).coerceAtLeast(0L)
                accUser[i] += u
                accSystem[i] += s
                accIdle[i] += id
            } else {
                val u = dOwnUser / cpus
                val s = dOwnSys / cpus
                val id = (dtTicks.toLong() - u - s).coerceAtLeast(0L)
                accUser[i] += u
                accSystem[i] += s
                accIdle[i] += id
            }
        }

        val totUser = accUser.sum()
        val totSys = accSystem.sum()
        val totIdle = accIdle.sum()
        val (procsRunning, procsTotal, lastPid) = countVisibleTasks()

        // Update exponential moving load averages based on real busy core fraction
        val dtS = dtMs / 1000.0
        val busyCores =
            if (snap != null && hasRealPolicy) {
                ((snap.cpu.totalUsagePct / 100.0) * snap.cpu.onlineCores).coerceAtLeast(0.0)
            } else {
                ((dOwnUser + dOwnSys).toDouble() / dtTicks).coerceAtLeast(0.0)
            }
        val instLoad = maxOf(busyCores, (procsRunning - 1).coerceAtLeast(0).toDouble())
        load1 = ewma(load1, instLoad, dtS, 60.0)
        load5 = ewma(load5, instLoad, dtS, 300.0)
        load15 = ewma(load15, instLoad, dtS, 900.0)

        write("stat") {
            buildString {
                appendLine("cpu  $totUser 0 $totSys $totIdle 0 0 0 0 0 0")
                for (i in 0 until cpus) {
                    appendLine("cpu$i ${accUser[i]} 0 ${accSystem[i]} ${accIdle[i]} 0 0 0 0 0 0")
                }
                appendLine("intr 0")
                appendLine("ctxt 0")
                appendLine("btime ${System.currentTimeMillis() / 1000 - uptimeS.toLong()}")
                appendLine("processes $procsTotal")
                appendLine("procs_running ${procsRunning.coerceAtLeast(1)}")
                appendLine("procs_blocked 0")
            }
        }

        val idleTimeS =
            if (snap != null) {
                (snap.deepSleepS * cpus + (uptimeS - snap.deepSleepS).coerceAtLeast(0.0) * cpus * (1.0 - (snap.cpu.totalUsagePct / 100.0))).coerceAtLeast(0.0)
            } else {
                uptimeS * cpus
            }
        write("uptime") { "%.2f %.2f\n".format(Locale.ROOT, uptimeS, idleTimeS) }

        write("loadavg") {
            "%.2f %.2f %.2f %d/%d %d\n".format(
                Locale.ROOT,
                load1,
                load5,
                load15,
                procsRunning.coerceAtLeast(1),
                procsTotal.coerceAtLeast(1),
                lastPid.coerceAtLeast(1),
            )
        }

        if (snap != null) {
            updateVmStat(snap.memInfoKb)
            val netText = formatNetDev(snap.netIfaces)
            if (netDevHidden) writeFile(File(dir, "net_dev"), netText)
            runtimeDir?.let { rt ->
                val bellDir = File(rt, "bellatrix")
                if (bellDir.isDirectory || bellDir.mkdirs()) {
                    writeFile(File(bellDir, "net_dev"), netText)
                    writeFile(File(bellDir, "sysinfo.json"), deviceInfo!!.liveJson(snap, load1, load5, load15) + "\n")
                }
            }
            sysDir?.let { s -> updateSysfs(s, snap) }
        }
    }

    private fun updateVmStat(memKb: Map<String, Long>) {
        if ("vmstat" !in hidden || memKb.isEmpty()) return
        val swapTotal = memKb["SwapTotal"] ?: 0L
        val swapFree = memKb["SwapFree"] ?: 0L
        val swapUsed = (swapTotal - swapFree).coerceAtLeast(0L)
        if (lastSwapUsedKb >= 0L) {
            val deltaPages = (swapUsed - lastSwapUsedKb) / 4L
            if (deltaPages > 0) pswpout += deltaPages else if (deltaPages < 0) pswpin += -deltaPages
        }
        lastSwapUsedKb = swapUsed
        val text =
            buildString {
                appendLine("nr_free_pages ${(memKb["MemFree"] ?: 0L) / 4L}")
                appendLine("nr_active_anon ${(memKb["Active(anon)"] ?: 0L) / 4L}")
                appendLine("nr_inactive_anon ${(memKb["Inactive(anon)"] ?: 0L) / 4L}")
                appendLine("nr_active_file ${(memKb["Active(file)"] ?: 0L) / 4L}")
                appendLine("nr_inactive_file ${(memKb["Inactive(file)"] ?: 0L) / 4L}")
                appendLine("nr_unevictable ${(memKb["Unevictable"] ?: 0L) / 4L}")
                appendLine("nr_mlock ${(memKb["Mlocked"] ?: 0L) / 4L}")
                appendLine("nr_anon_pages ${(memKb["AnonPages"] ?: 0L) / 4L}")
                appendLine("nr_mapped ${(memKb["Mapped"] ?: 0L) / 4L}")
                appendLine("nr_shmem ${(memKb["Shmem"] ?: 0L) / 4L}")
                appendLine("nr_dirty ${(memKb["Dirty"] ?: 0L) / 4L}")
                appendLine("nr_writeback ${(memKb["Writeback"] ?: 0L) / 4L}")
                appendLine("nr_slab_reclaimable ${(memKb["SReclaimable"] ?: 0L) / 4L}")
                appendLine("nr_slab_unreclaimable ${(memKb["SUnreclaim"] ?: 0L) / 4L}")
                appendLine("nr_kernel_stack ${(memKb["KernelStack"] ?: 0L) / 4L}")
                appendLine("nr_page_table_pages ${(memKb["PageTables"] ?: 0L) / 4L}")
                appendLine("pgpgin $pgpgin")
                appendLine("pgpgout $pgpgout")
                appendLine("pswpin $pswpin")
                appendLine("pswpout $pswpout")
            }
        writeFile(File(dir, "vmstat"), text)
    }

    private fun formatNetDev(ifaces: List<DeviceInfo.LiveNetIface>): String =
        buildString {
            appendLine("Inter-|   Receive                                                |  Transmit")
            appendLine(" face |bytes    packets errs drop fifo frame compressed multicast|bytes    packets errs drop fifo colls carrier compressed")
            for (i in ifaces) {
                appendLine(
                    "%6s: %7d %7d %4d %4d %4d %5d %10d %9d %8d %7d %4d %4d %4d %5d %7d %10d".format(
                        Locale.ROOT,
                        i.name,
                        i.rxBytes,
                        i.rxPackets,
                        0,
                        0,
                        0,
                        0,
                        0,
                        0,
                        i.txBytes,
                        i.txPackets,
                        0,
                        0,
                        0,
                        0,
                        0,
                        0,
                    ),
                )
            }
        }

    /** Populates standard Linux /sys/class/{power_supply,thermal,hwmon,net,kgsl} inside [sysRoot]. */
    private fun updateSysfs(
        sysRoot: File,
        snap: DeviceInfo.LiveSnapshot,
    ) {
        // 1. /sys/class/power_supply/battery (formatted strictly for btop + standard tools)
        val batDir = File(sysRoot, "class/power_supply/battery")
        if (batDir.isDirectory || batDir.mkdirs()) {
            val b = snap.battery
            writeSys(batDir, "type", "Battery")
            writeSys(batDir, "present", if (b.present) "1" else "0")
            writeSys(batDir, "status", b.sysfsStatus)
            writeSys(batDir, "capacity", b.level.toString())
            writeSys(batDir, "health", b.sysfsHealth)
            b.technology?.let { writeSys(batDir, "technology", it) }
            b.tempC?.let { writeSys(batDir, "temp", (it * 10.0).toInt().toString()) }
            b.voltageV?.let { writeSys(batDir, "voltage_now", (it * 1_000_000.0).toLong().toString()) }
            b.currentMa?.let { writeSys(batDir, "current_now", (it * 1000L).toString()) }
            b.currentAvgMa?.let { writeSys(batDir, "current_avg", (it * 1000L).toString()) }
            b.watts?.let { writeSys(batDir, "power_now", (kotlin.math.abs(it) * 1_000_000.0).toLong().toString()) }
            b.chargeCounterMah?.let { writeSys(batDir, "charge_now", (it * 1000L).toString()) }
            val fullMah = b.designCapacityMah ?: b.chargeCounterMah?.let { if (b.level > 0) (it * 100) / b.level else null }
            fullMah?.let {
                writeSys(batDir, "charge_full", (it * 1000L).toString())
                writeSys(batDir, "charge_full_design", (it * 1000L).toString())
            }
            val energyNowUwh =
                b.energyCounterNwh?.let { it / 1000L }
                    ?: if (b.chargeCounterMah != null && b.voltageV != null) (b.chargeCounterMah * b.voltageV * 1000.0).toLong() else null
            val energyFullUwh =
                if (fullMah != null && b.voltageV != null) (fullMah * b.voltageV * 1000.0).toLong() else null
            if (energyNowUwh != null && energyFullUwh != null) {
                writeSys(batDir, "energy_now", energyNowUwh.toString())
                writeSys(batDir, "energy_full", energyFullUwh.toString())
            }
            b.cycles?.let { writeSys(batDir, "cycle_count", it.toString()) }
        }

        // 2. /sys/class/thermal/thermal_zone*
        val thermalRoot = File(sysRoot, "class/thermal")
        if (thermalRoot.isDirectory || thermalRoot.mkdirs()) {
            for (z in snap.thermalZones) {
                val zd = File(thermalRoot, "thermal_zone${z.index}")
                if (zd.isDirectory || zd.mkdirs()) {
                    writeSys(zd, "type", z.type)
                    writeSys(zd, "temp", (z.tempC * 1000.0).toInt().toString())
                }
            }
        }

        // 3. /sys/class/hwmon/hwmon0 (so stock btop and sensors pick up live temperatures natively!)
        val hwmonDir = File(sysRoot, "class/hwmon/hwmon0")
        if (hwmonDir.isDirectory || hwmonDir.mkdirs()) {
            writeSys(hwmonDir, "name", "bellatrix_thermal")
            // Put CPU/SoC-like zones first (at most 12 entries to keep hwmon tidy)
            val ordered =
                snap.thermalZones.sortedBy { z ->
                    val t = z.type.lowercase(Locale.ROOT)
                    when {
                        "cpu" in t || "soc" in t || "tsens" in t || "ap" in t -> 0
                        "gpu" in t -> 1
                        "batt" in t -> 2
                        else -> 3
                    }
                }.take(12)
            ordered.forEachIndexed { idx, z ->
                val n = idx + 1
                writeSys(hwmonDir, "temp${n}_label", z.type)
                writeSys(hwmonDir, "temp${n}_input", (z.tempC * 1000.0).toInt().toString())
            }
            snap.battery.voltageV?.let { writeSys(hwmonDir, "in0_input", (it * 1000.0).toInt().toString()) }
            snap.battery.currentMa?.let { writeSys(hwmonDir, "curr1_input", it.toString()) }
            snap.battery.watts?.let { writeSys(hwmonDir, "power1_input", (kotlin.math.abs(it) * 1_000_000.0).toLong().toString()) }
        }

        // 4. /sys/class/net/<iface>/statistics/*
        val netRoot = File(sysRoot, "class/net")
        if (netRoot.isDirectory || netRoot.mkdirs()) {
            for (i in snap.netIfaces) {
                val id = File(netRoot, i.name)
                val sd = File(id, "statistics")
                if (sd.isDirectory || sd.mkdirs()) {
                    writeSys(id, "operstate", i.operState)
                    writeSys(id, "mtu", i.mtu.toString())
                    if (i.linkMbps > 0) writeSys(id, "speed", i.linkMbps.toString())
                    writeSys(sd, "rx_bytes", i.rxBytes.toString())
                    writeSys(sd, "tx_bytes", i.txBytes.toString())
                    writeSys(sd, "rx_packets", i.rxPackets.toString())
                    writeSys(sd, "tx_packets", i.txPackets.toString())
                    writeSys(sd, "rx_errors", "0")
                    writeSys(sd, "tx_errors", "0")
                    writeSys(sd, "rx_dropped", "0")
                    writeSys(sd, "tx_dropped", "0")
                }
            }
        }

        // 5. /sys/class/kgsl/kgsl-3d0/* (Qualcomm Adreno mirror when readable by the host app)
        val g = snap.gpu
        if (g.model != null || g.busyPct != null || g.curFreqHz != null || g.tempC != null) {
            val kgslDir = File(sysRoot, "class/kgsl/kgsl-3d0")
            val devfreqDir = File(kgslDir, "devfreq")
            if (devfreqDir.isDirectory || devfreqDir.mkdirs()) {
                g.model?.let { writeSys(kgslDir, "gpu_model", it) }
                g.busyPct?.let { writeSys(kgslDir, "gpu_busy_percentage", "${it.toInt()} %") }
                g.maxFreqHz?.let { writeSys(kgslDir, "max_gpuclk", it.toString()) }
                g.tempC?.let { writeSys(kgslDir, "temp", (it * 1000.0).toInt().toString()) }
                g.curFreqHz?.let { writeSys(devfreqDir, "cur_freq", it.toString()) }
            }
        }
    }

    /** Sums utime/stime over all processes we can see. */
    private fun ownCpuTicks(): Pair<Long, Long> {
        var user = 0L
        var system = 0L
        File("/proc").listFiles { f -> f.name.all(Char::isDigit) }.orEmpty().forEach { p ->
            val fields = statFields(p) ?: return@forEach
            user += fields.getOrNull(11)?.toLongOrNull() ?: 0
            system += fields.getOrNull(12)?.toLongOrNull() ?: 0
        }
        return user to system
    }

    private fun countVisibleTasks(): Triple<Int, Int, Int> {
        var running = 0
        var total = 0
        var lastPid = 1
        File("/proc").listFiles { f -> f.name.all(Char::isDigit) }.orEmpty().forEach { p ->
            val pid = p.name.toIntOrNull() ?: return@forEach
            if (pid > lastPid) lastPid = pid
            val fields = statFields(p) ?: return@forEach
            total += fields.getOrNull(17)?.toIntOrNull()?.coerceAtLeast(1) ?: 1
            if (fields.getOrNull(0) == "R") running++
        }
        return Triple(running.coerceAtLeast(1), total.coerceAtLeast(1), lastPid)
    }

    private fun statFields(p: File): List<String>? =
        runCatching {
            val s = File(p, "stat").readText()
            val end = s.lastIndexOf(')')
            if (end < 0) null else s.substring(end + 2).split(' ')
        }.getOrNull()

    private fun ewma(
        prev: Double,
        sample: Double,
        dtS: Double,
        windowS: Double,
    ): Double {
        val alpha = 1.0 - exp(-dtS / windowS)
        return prev + alpha * (sample - prev)
    }

    private inline fun write(
        name: String,
        content: () -> String,
    ) {
        if (name !in hidden) return
        writeFile(File(dir, name), content())
    }

    private fun writeSys(
        parent: File,
        name: String,
        value: String,
    ) = writeFile(File(parent, name), value + "\n")

    private fun writeFile(
        target: File,
        content: String,
    ) {
        runCatching {
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeText(content)
            tmp.renameTo(target)
        }
    }
}
