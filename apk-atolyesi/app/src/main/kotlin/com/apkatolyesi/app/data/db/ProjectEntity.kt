package com.apkatolyesi.app.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.apkatolyesi.core.model.BackBehavior
import com.apkatolyesi.core.model.Orientation
import com.apkatolyesi.core.model.ShellConfig

@Entity(tableName = "projects")
data class ProjectEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val packageName: String,
    val versionName: String = "1.0",
    /** Bir sonraki derlemede kullanılacak sürüm kodu. Her başarılı derlemeden sonra 1 artar. */
    val versionCode: Int = 1,
    val lastBuiltVersionCode: Int? = null,
    val lastBuildAt: Long? = null,
    val lastApkPath: String? = null,
    val lastAabPath: String? = null,
    val orientation: String = Orientation.AUTO.jsonValue,
    val fullscreen: Boolean = false,
    val keepScreenOn: Boolean = false,
    val statusBarColor: String = "#000000",
    val backBehavior: String = BackBehavior.NAVIGATE_BACK.jsonValue,
    val iconColor: Int = 0xFF3949AB.toInt(),
    val hasCustomIcon: Boolean = false,
    val developerName: String = "",
    val contactEmail: String = "",
    /** Mağaza kontrol listesinde işaretlenen maddeler (virgülle ayrılmış anahtarlar). */
    val checklist: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
) {
    fun shellConfig(): ShellConfig = ShellConfig(
        orientation = Orientation.fromJson(orientation),
        fullscreen = fullscreen,
        keepScreenOn = keepScreenOn,
        statusBarColor = if (ShellConfig.COLOR_REGEX.matches(statusBarColor)) statusBarColor else "#000000",
        backBehavior = BackBehavior.fromJson(backBehavior),
    )

    fun checkedItems(): Set<String> = checklist.split(',').filter { it.isNotBlank() }.toSet()
}
