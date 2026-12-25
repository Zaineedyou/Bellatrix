package com.bellatrixos.app_settings.fragments

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Bundle
import android.util.AttributeSet
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import com.bumptech.glide.Glide
import com.bellatrixos.R
import com.bellatrixos.system.openUrl
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL

/** The project's About page: a festive card with the repo links and the people behind it. */
class UIAboutProject : Fragment() {

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = inflater.inflate(R.layout.settings_about_project, container, false)

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        val context = requireContext()
        view.findViewById<View>(R.id.about_see_source)
            .setOnClickListener { context.openUrl(getString(R.string.about_repo_url)) }
        view.findViewById<View>(R.id.about_discord)
            .setOnClickListener { context.openUrl(getString(R.string.about_discord_url)) }

        val founder = view.findViewById<LinearLayout>(R.id.about_founder_list)
        person(
            founder,
            getString(R.string.about_founder_name),
            getString(R.string.about_founder_avatar),
            profileUrl = null,
            socials = listOf(
                R.drawable.about_ic_discord to getString(R.string.about_founder_discord),
                R.drawable.about_ic_instagram to getString(R.string.about_founder_instagram),
                R.drawable.about_ic_github to getString(R.string.about_founder_github),
            ),
        )

        loadContributors(view)
    }

    private fun person(
        list: LinearLayout,
        name: String,
        avatarUrl: String,
        profileUrl: String?,
        socials: List<Pair<Int, String>> = emptyList(),
    ) {
        val context = requireContext()
        val density = resources.displayMetrics.density
        val dp = { value: Int -> (value * density).toInt() }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            if (profileUrl != null) {
                isClickable = true
                val background = TypedValue()
                context.theme.resolveAttribute(android.R.attr.selectableItemBackground, background, true)
                setBackgroundResource(background.resourceId)
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                if (list.childCount > 0) topMargin = dp(6)
            }
        }
        val head = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        val avatar = ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundResource(R.drawable.about_avatar_bg)
        }
        Glide.with(context).load(avatarUrl).circleCrop().into(avatar)
        val label = TextView(context).apply {
            text = name
            setTextColor(0xFFFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(dp(10), 0, dp(10), 0)
        }
        head.addView(avatar)
        head.addView(label)
        row.addView(head)
        if (socials.isNotEmpty()) {
            val icons = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    topMargin = dp(8)
                    marginStart = dp(50)
                }
            }
            socials.forEach { (icon, url) ->
                icons.addView(ImageView(context).apply {
                    setImageResource(icon)
                    layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply {
                        marginEnd = dp(14)
                    }
                    setOnClickListener { context.openUrl(url) }
                })
            }
            row.addView(icons)
        }
        profileUrl?.let { url -> row.setOnClickListener { context.openUrl(url) } }
        list.addView(row)
    }

    private fun loadContributors(view: View) {
        val list = view.findViewById<LinearLayout>(R.id.about_contributors_list)
        val empty = view.findViewById<TextView>(R.id.about_contributors_empty)
        val apiUrl = getString(R.string.about_contributors_api)
        val founderName = getString(R.string.about_founder_name)
        Thread {
            val people = try {
                val connection = URL(apiUrl).openConnection() as HttpURLConnection
                connection.setRequestProperty("User-Agent", "RunaForma")
                connection.setRequestProperty("Accept", "application/vnd.github+json")
                val body = connection.inputStream.bufferedReader().readText()
                val array = JSONArray(body)
                (0 until array.length()).map { array.getJSONObject(it) }
                    .filter {
                        val login = it.optString("login")
                        login != founderName && !login.contains("bot", ignoreCase = true)
                    }
                    .map {
                        Triple(
                            it.optString("login"),
                            it.optString("avatar_url"),
                            it.optString("html_url"),
                        )
                    }
            } catch (e: Exception) {
                emptyList()
            }
            view.post {
                if (!isAdded) return@post
                if (people.isEmpty()) empty.visibility = View.VISIBLE
                people.forEach { (name, avatar, url) -> person(list, name, avatar, url) }
            }
        }.start()
    }
}

/** Tiles the Christmas pattern bitmap behind the About card content. */
class FestivePatternView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {
    private val tile = BitmapFactory
        .decodeResource(resources, R.drawable.about_xmas_pattern)
        ?.let { Bitmap.createScaledBitmap(it, it.width * 2, it.height * 2, true) }
    private val paint = Paint().apply { alpha = 90 }

    override fun onDraw(canvas: Canvas) {
        val t = tile ?: return
        var y = 0f
        while (y < height) {
            var x = 0f
            while (x < width) {
                canvas.drawBitmap(t, x, y, paint)
                x += t.width
            }
            y += t.height
        }
    }
}
