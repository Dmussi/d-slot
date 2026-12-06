package com.dmussi.dslot

import android.app.Activity
import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * The player's own ScreenScraper account (Dmussi fork), as ES-DE asks for
 * it: every label lookup carries it (ssid / sspassword) beside the app's
 * developer identity, so the daily quota and threads are the player's.
 * Kept on this device only.
 */
internal object ScreenScraperAccount {
    private const val PREFS = "dslot_screenscraper"
    private const val KEY_USER = "user"
    private const val KEY_PASSWORD = "password"
    private const val USER_INFO = "https://api.screenscraper.fr/api2/ssuserInfos.php"

    fun user(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_USER, "").orEmpty()

    /** (user, password), or null when none is saved. */
    fun login(context: Context): Pair<String, String>? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val user = prefs.getString(KEY_USER, "").orEmpty()
        val password = prefs.getString(KEY_PASSWORD, "").orEmpty()
        return if (user.isBlank() || password.isBlank()) null else user to password
    }

    fun save(context: Context, user: String, password: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_USER, user.trim()).putString(KEY_PASSWORD, password).apply()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }

    /** The account's part of a request URL, empty without one. */
    fun query(login: Pair<String, String>?): String {
        val (user, password) = login ?: return ""
        fun enc(value: String) = URLEncoder.encode(value, "UTF-8")
        return "&ssid=${enc(user)}&sspassword=${enc(password)}"
    }

    /** What ScreenScraper says of an account, for the Test button. */
    sealed class Check {
        data class Ok(val level: String, val requestsToday: Int, val maxPerDay: Int, val threads: Int) : Check()
        data class Refused(val why: String) : Check()
    }

    /** Reads ssuserInfos' reply (its "response"."ssuser"). */
    fun parseUserInfo(body: String): Check {
        val user = try {
            JSONObject(body).optJSONObject("response")?.optJSONObject("ssuser")
        } catch (_: Exception) { null } ?: return Check.Refused("ScreenScraper sent an unexpected reply.")
        return Check.Ok(
            level = user.optString("niveau"),
            requestsToday = user.optString("requeststoday").toIntOrNull() ?: 0,
            maxPerDay = user.optString("maxrequestsperday").toIntOrNull() ?: 0,
            threads = user.optString("maxthreads").toIntOrNull() ?: 1,
        )
    }

    /** Asks ScreenScraper about the account (network: never on the UI thread). */
    fun test(dev: Triple<String, String, String>?, user: String, password: String): Check {
        val (id, devPassword, soft) = dev
            ?: return Check.Refused("This build has no ScreenScraper developer keys.")
        fun enc(value: String) = URLEncoder.encode(value, "UTF-8")
        val url = "$USER_INFO?devid=${enc(id)}&devpassword=${enc(devPassword)}&softname=${enc(soft)}" +
            "&output=json" + query(user to password)
        val connection = URL(url).openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 12_000
            connection.readTimeout = 15_000
            val code = connection.responseCode
            val body = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            when (code) {
                200 -> parseUserInfo(body)
                401, 403 -> Check.Refused("Wrong username or password.")
                423 -> Check.Refused("ScreenScraper's API is closed for now. Try later.")
                429, 430 -> Check.Refused("Today's ScreenScraper quota is used up.")
                else -> Check.Refused("ScreenScraper answered HTTP $code.")
            }
        } catch (error: Exception) {
            Check.Refused("Couldn't reach ScreenScraper.")
        } finally {
            connection.disconnect()
        }
    }

    /** Settings > Artwork > ScreenScraper: sign in, test, or sign out. */
    fun openWindow(activity: Activity, onClose: () -> Unit) {
        val saved = login(activity)
        val dialog = DSlotModalDialog(activity, "SCREENSCRAPER",
            "Your own screenscraper.fr account, for cartridge labels. Saved on this handheld only.",
            onDismiss = onClose)
        val userField = dialog.addInput("USERNAME", "screenscraper.fr username")
        val passwordField = dialog.addInput("PASSWORD", "password", password = true)
        userField.setText(saved?.first.orEmpty())
        passwordField.setText(saved?.second.orEmpty())
        dialog.addButton("TEST AND SAVE") {
            val user = userField.text.toString().trim()
            val password = passwordField.text.toString()
            if (user.isBlank() || password.isBlank()) {
                dialog.setError("Enter your username and password.")
                return@addButton
            }
            dialog.setBusy(true)
            Thread({
                val result = test(HomeCartLabels.developer(), user, password)
                activity.runOnUiThread {
                    dialog.setBusy(false)
                    when (result) {
                        is Check.Ok -> {
                            save(activity, user, password)
                            HomeCartLabels.resetForRefresh()
                            dialog.setMessage("Signed in. Today: ${result.requestsToday} of " +
                                "${result.maxPerDay} lookups used.")
                        }
                        is Check.Refused -> dialog.setError(result.why)
                    }
                }
            }, "slot-screenscraper-test").start()
        }
        if (saved != null) {
            dialog.addButton("SIGN OUT") {
                clear(activity)
                dialog.dismiss()
            }
        }
        dialog.addButton("DONE") { dialog.dismiss() }
        dialog.show()
        dialog.focusFirst()
    }
}
