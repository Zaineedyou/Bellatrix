package com.bellatrixos.app_settings.fragments

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.annotation.StringRes
import androidx.fragment.app.Fragment
import com.bellatrixos.R
import com.bellatrixos.system.openUrl
import com.bellatrixos.widgets.cards.UISettingsCard

/** The project's About page: the app and its repository first, then the people behind it. */
class UIAboutProject : Fragment() {
    private companion object {
        const val REPO = "https://github.com/Zaineedyou/Bellatrix"
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = inflater.inflate(R.layout.settings_about_project, container, false)

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        val repo = view.findViewById<LinearLayout>(R.id.about_repo_list)
        link(repo, R.string.about_repository, R.string.about_repository_subtitle, REPO)
        link(repo, R.string.about_changelog, R.string.about_changelog_subtitle, "$REPO/blob/master/CHANGELOG.md")
        link(repo, R.string.about_issues, R.string.about_issues_subtitle, "$REPO/issues")
        link(repo, R.string.about_license, R.string.about_license_subtitle, "$REPO/blob/master/LICENSE")

        val people = view.findViewById<LinearLayout>(R.id.about_people_list)
        link(people, R.string.about_creator_name, R.string.about_creator, "https://github.com/Zaineedyou")
        link(people, R.string.about_contributors, R.string.about_contributors_subtitle, "$REPO/graphs/contributors")
    }

    private fun link(
        list: LinearLayout,
        @StringRes title: Int,
        @StringRes subtitle: Int,
        url: String,
    ) {
        val context = requireContext()
        val card = UISettingsCard(context)
        card.layoutParams =
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = (2 * resources.displayMetrics.density).toInt() }
        card.setImage(R.drawable.ic_open_20_regular)
        card.setTitle(getString(title))
        card.setSubtitle(getString(subtitle))
        card.setOnCardClickListener { context.openUrl(url) }
        list.addView(card)
    }
}
