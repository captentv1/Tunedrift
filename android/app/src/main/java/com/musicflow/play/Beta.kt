package com.musicflow.play

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Beta test (for the developer). Hidden: 7 taps on "Version …" in Settings → About turn it on.
 * - The app then also updates to test versions (GitHub pre-releases), which the family does not get.
 * - New functions being tried are listed in Settings → About → Beta test, each with its own switch.
 * - A test version is confirmed (it becomes the version for everyone) or a bug is reported, from the app: both open
 *   GitHub with the text already written; nothing secret is kept in the app.
 * Leaving the beta never goes back to an older version (that would mean uninstalling, so losing the library): the app
 * simply waits for the next confirmed version.
 */
object Beta {
    const val REPO = "https://github.com/captentv1/Tunedrift"
    const val TAPS = 7

    /** A new function in test. Add one to [features], and use it only where [on] says so. */
    data class Feature(val key: String, val title: String, val text: String)

    /** The new functions in test in this version (empty: nothing in test right now). */
    val features: List<Feature> = listOf()

    val active: Boolean get() = !Td.isPlay && Td.prefs.betaMode.value

    /** A function in test is used only in beta mode, and if its switch is not turned off. */
    fun on(key: String): Boolean = active && key !in Td.prefs.betaOff.value

    /** Is this version a test version still waiting for a confirmation? null: not known (offline, error). */
    suspend fun isTestVersion(): Boolean? = withContext(Dispatchers.IO) {
        try {
            com.musicflow.play.online.Online.guard()
            val c = URL("https://api.github.com/repos/captentv1/Tunedrift/releases/tags/v${BuildConfig.VERSION_NAME}").openConnection() as HttpURLConnection
            c.connectTimeout = 10000; c.readTimeout = 15000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("User-Agent", "Tunedrift")
            if (c.responseCode != 200) return@withContext null
            JSONObject(c.inputStream.bufferedReader().readText()).optBoolean("prerelease")
        } catch (e: Exception) { null }
    }

    private fun open(ctx: Context, url: String) {
        try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { }
    }

    /** Opens GitHub on "Confirm a test version": one tap on "Run workflow" makes it the version for everyone. */
    fun confirm(ctx: Context) = open(ctx, "$REPO/actions/workflows/confirm-release.yml")

    /** Opens a new GitHub issue with the version, the phone and the last crash already written. */
    fun reportBug(ctx: Context) {
        val v = BuildConfig.VERSION_NAME
        val crash = CrashLog.last(ctx)
        val body = "**What happened?**\n\n\n**What should have happened?**\n\n\n---\n" +
            "Version: $v${if (active) " (beta test)" else ""}\nPhone: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}\n" +
            (if (crash.isNotEmpty()) "Last crash: ${crash.take(600)}\n" else "")
        open(ctx, "$REPO/issues/new?labels=bug&title=" + Uri.encode("Bug in $v: ") + "&body=" + Uri.encode(body))
    }

    /** The part of CHANGELOG.md for this version, in plain text (no ** marks). */
    fun news(ctx: Context): String = try {
        val all = ctx.assets.open("CHANGELOG.md").bufferedReader().readText()
        val part = all.substringAfter("\n## ").substringBefore("\n## ")
        if (!part.startsWith(BuildConfig.VERSION_NAME)) "" else plain(part.lines().drop(1).joinToString("\n"))
    } catch (e: Exception) { "" }

    /** The changelog's text without its marks: no "**" or "`", and "•" for the points of a list. */
    fun plain(md: String): String = md.replace("**", "").replace("`", "").lines()
        .joinToString("\n") { l -> Regex("""^(\s*)- """).replace(l) { it.groupValues[1] + "• " } }.trim()
}
