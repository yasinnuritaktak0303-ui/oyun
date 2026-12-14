package com.apkatolyesi.app.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.apkatolyesi.app.R
import com.apkatolyesi.app.data.db.ProjectEntity
import com.apkatolyesi.app.ui.common.Messages
import com.apkatolyesi.app.ui.common.SectionCard
import com.apkatolyesi.app.ui.common.TextInput
import com.apkatolyesi.core.model.BackBehavior
import com.apkatolyesi.core.model.Orientation
import com.apkatolyesi.core.model.VersionRules

val STATUS_BAR_PRESETS = listOf("#000000", "#FFFFFF", "#121212", "#1A237E", "#283593", "#0D47A1", "#004D40", "#1B5E20", "#B71C1C", "#E65100", "#4A148C", "#37474F")

fun parseColor(hex: String): Color? = runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrNull()

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsTab(
    project: ProjectEntity,
    form: SettingsForm,
    packageInUse: Boolean,
    onFormChange: ((SettingsForm) -> SettingsForm) -> Unit,
    onSuggestPackage: () -> Unit,
    onOrientation: (Orientation) -> Unit,
    onFullscreen: (Boolean) -> Unit,
    onKeepScreenOn: (Boolean) -> Unit,
    onBackBehavior: (BackBehavior) -> Unit,
    onStatusBarColor: (String) -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val cardModifier = Modifier.widthIn(max = 720.dp)
        SectionCard(stringResource(R.string.settings_identity), cardModifier) {
            TextInput(
                value = form.name,
                onValueChange = { v -> onFormChange { it.copy(name = v.take(50)) } },
                label = stringResource(R.string.settings_app_name),
                error = if (form.name.isBlank()) stringResource(R.string.precheck_empty_name) else null,
            )
            val pkgError = form.packageError
            TextInput(
                value = form.packageName,
                onValueChange = { v -> onFormChange { it.copy(packageName = v.trim().take(150)) } },
                label = stringResource(R.string.settings_package),
                keyboardType = KeyboardType.Uri,
                error = pkgError?.let { stringResource(Messages.packageError(it)) },
                helper = if (packageInUse) stringResource(R.string.settings_package_in_use) else stringResource(R.string.settings_package_helper),
            )
            TextButton(onClick = onSuggestPackage) { Text(stringResource(R.string.settings_package_suggest)) }
            TextInput(
                value = form.versionName,
                onValueChange = { v -> onFormChange { it.copy(versionName = v.take(50)) } },
                label = stringResource(R.string.settings_version_name),
                error = if (!form.versionNameValid) stringResource(R.string.settings_version_name_error) else null,
            )
            TextInput(
                value = form.versionCode,
                onValueChange = { v -> onFormChange { it.copy(versionCode = v.filter(Char::isDigit).take(10)) } },
                label = stringResource(R.string.settings_version_code),
                keyboardType = KeyboardType.Number,
                error = if (!form.versionCodeValid) stringResource(R.string.settings_version_code_error, VersionRules.MAX_VERSION_CODE) else null,
                helper = project.lastBuiltVersionCode?.let { stringResource(R.string.settings_version_code_last, it) }
                    ?: stringResource(R.string.settings_version_code_helper),
            )
        }

        SectionCard(stringResource(R.string.settings_screen), cardModifier) {
            Text(stringResource(R.string.settings_orientation), style = MaterialTheme.typography.labelLarge)
            val orientation = Orientation.fromJson(project.orientation)
            val options = listOf(
                Orientation.PORTRAIT to R.string.orientation_portrait,
                Orientation.LANDSCAPE to R.string.orientation_landscape,
                Orientation.AUTO to R.string.orientation_auto,
            )
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                options.forEachIndexed { index, (value, label) ->
                    SegmentedButton(
                        selected = orientation == value,
                        onClick = { onOrientation(value) },
                        shape = SegmentedButtonDefaults.itemShape(index, options.size),
                    ) { Text(stringResource(label)) }
                }
            }
            SwitchRow(stringResource(R.string.settings_fullscreen), stringResource(R.string.settings_fullscreen_helper), project.fullscreen, onFullscreen)
            SwitchRow(stringResource(R.string.settings_keep_screen_on), null, project.keepScreenOn, onKeepScreenOn)

            Text(stringResource(R.string.settings_status_bar_color), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                STATUS_BAR_PRESETS.forEach { hex ->
                    val color = parseColor(hex) ?: Color.Black
                    val selected = form.statusBarColor.equals(hex, ignoreCase = true)
                    Box(
                        Modifier.size(36.dp).clip(CircleShape).background(color)
                            .border(if (selected) 3.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape)
                            .clickable { onStatusBarColor(hex) },
                    )
                }
            }
            TextInput(
                value = form.statusBarColor,
                onValueChange = { v -> onFormChange { it.copy(statusBarColor = v.take(7)) } },
                label = stringResource(R.string.settings_color_hex),
                error = if (!form.colorValid) stringResource(R.string.settings_color_error) else null,
                trailing = {
                    parseColor(form.statusBarColor)?.takeIf { form.colorValid }?.let {
                        Box(Modifier.size(24.dp).clip(CircleShape).background(it).border(1.dp, MaterialTheme.colorScheme.outline, CircleShape))
                    }
                },
            )
        }

        SectionCard(stringResource(R.string.settings_back_behavior), cardModifier) {
            val current = BackBehavior.fromJson(project.backBehavior)
            listOf(
                BackBehavior.NAVIGATE_BACK to R.string.back_navigate,
                BackBehavior.CONFIRM_EXIT to R.string.back_confirm,
                BackBehavior.DISABLED to R.string.back_disabled,
            ).forEach { (value, label) ->
                Row(
                    Modifier.fillMaxWidth().selectable(selected = current == value, onClick = { onBackBehavior(value) }, role = Role.RadioButton)
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = current == value, onClick = null)
                    Text(stringResource(label), modifier = Modifier.padding(start = 12.dp))
                }
            }
        }

        SectionCard(stringResource(R.string.settings_developer), cardModifier) {
            TextInput(
                value = form.developerName,
                onValueChange = { v -> onFormChange { it.copy(developerName = v.take(60)) } },
                label = stringResource(R.string.settings_developer_name),
            )
            TextInput(
                value = form.contactEmail,
                onValueChange = { v -> onFormChange { it.copy(contactEmail = v.trim().take(100)) } },
                label = stringResource(R.string.settings_contact_email),
                keyboardType = KeyboardType.Email,
                helper = stringResource(R.string.settings_contact_email_helper),
            )
        }
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
