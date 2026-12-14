package com.apkatolyesi.shell

import android.content.res.AssetManager
import android.graphics.Color
import org.json.JSONObject

/** assets/app_config.json dosyasından okunan ayarlar. */
class ShellConfig(
    val orientation: String,
    val fullscreen: Boolean,
    val keepScreenOn: Boolean,
    val statusBarColor: Int,
    val backBehavior: String,
) {
    companion object {
        const val ORIENTATION_LANDSCAPE = "landscape"
        const val ORIENTATION_PORTRAIT = "portrait"
        const val BACK_NAVIGATE = "back"
        const val BACK_CONFIRM = "confirm"
        const val BACK_DISABLED = "disabled"

        fun load(assets: AssetManager): ShellConfig {
            val json = try {
                assets.open("app_config.json").use { JSONObject(it.readBytes().toString(Charsets.UTF_8)) }
            } catch (e: Exception) {
                JSONObject()
            }
            val color = try {
                Color.parseColor(json.optString("statusBarColor", "#000000"))
            } catch (e: IllegalArgumentException) {
                Color.BLACK
            }
            return ShellConfig(
                orientation = json.optString("orientation", "auto"),
                fullscreen = json.optBoolean("fullscreen", false),
                keepScreenOn = json.optBoolean("keepScreenOn", false),
                statusBarColor = color,
                backBehavior = json.optString("backBehavior", BACK_NAVIGATE),
            )
        }
    }
}
