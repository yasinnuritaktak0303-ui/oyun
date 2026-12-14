package com.apkatolyesi.app.ui.editor

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.apkatolyesi.app.R
import com.apkatolyesi.app.data.db.ProjectEntity
import com.apkatolyesi.app.ui.common.SectionCard
import com.apkatolyesi.app.ui.projects.ProjectIcon
import com.apkatolyesi.app.util.BitmapIconRenderer
import com.apkatolyesi.app.util.IconFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private val LETTER_COLORS = listOf(
    0xFF3949AB, 0xFF1E88E5, 0xFF00897B, 0xFF43A047, 0xFFF4511E, 0xFFE53935,
    0xFF8E24AA, 0xFF6D4C41, 0xFF546E7A, 0xFFFFB300, 0xFF212121, 0xFFD81B60,
).map { it.toInt() }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun IconTab(
    project: ProjectEntity,
    iconFile: File,
    onIconCropped: (Bitmap) -> Unit,
    onRemoveIcon: () -> Unit,
    onColor: (Int) -> Unit,
    onError: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var cropSource by remember { mutableStateOf<Bitmap?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                val bitmap = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.use { it.readBytes() }?.let { IconFiles.decodeSampled(it) }
                    }.getOrNull()
                }
                if (bitmap == null) onError() else cropSource = bitmap
            }
        }
    }

    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val cardModifier = Modifier.widthIn(max = 720.dp)
        SectionCard(stringResource(R.string.icon_preview), cardModifier) {
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.Bottom) {
                ProjectIcon(project, iconFile, sizeDp = 96)
                ProjectIcon(project, iconFile, sizeDp = 64)
                ProjectIcon(project, iconFile, sizeDp = 48)
            }
            Text(
                stringResource(if (project.hasCustomIcon) R.string.icon_custom_info else R.string.icon_letter_info),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                    Icon(painterResource(R.drawable.ic_image), contentDescription = null)
                    Text(stringResource(R.string.icon_pick), modifier = Modifier.padding(start = 8.dp))
                }
                if (project.hasCustomIcon) {
                    OutlinedButton(onClick = onRemoveIcon) { Text(stringResource(R.string.icon_remove)) }
                }
            }
        }
        SectionCard(stringResource(R.string.icon_letter_color), cardModifier) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LETTER_COLORS.forEach { color ->
                    val selected = project.iconColor == color
                    Box(
                        Modifier.size(40.dp).clip(CircleShape).background(Color(color))
                            .border(if (selected) 3.dp else 0.dp, MaterialTheme.colorScheme.primary, CircleShape)
                            .clickable { onColor(color) },
                    )
                }
            }
        }
    }

    cropSource?.let { source ->
        CropDialog(
            source = source,
            onCropped = { cropSource = null; onIconCropped(it) },
            onDismiss = { cropSource = null },
        )
    }
}

/** Resmi parmakla kaydırıp yakınlaştırarak kare olarak kırpma diyalogu. */
@Composable
private fun CropDialog(source: Bitmap, onCropped: (Bitmap) -> Unit, onDismiss: () -> Unit) {
    val image = remember(source) { source.asImageBitmap() }
    val boxDp = 280.dp
    val boxPx = with(LocalDensity.current) { boxDp.toPx() }
    val baseScale = boxPx / min(source.width, source.height)
    var zoom by remember(source) { mutableFloatStateOf(1f) }
    var offset by remember(source) { mutableStateOf(Offset.Zero) }

    fun clamp(o: Offset, z: Float): Offset {
        val dw = source.width * baseScale * z
        val dh = source.height * baseScale * z
        val maxX = max(0f, (dw - boxPx) / 2f)
        val maxY = max(0f, (dh - boxPx) / 2f)
        return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.icon_crop_title)) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.icon_crop_hint), style = MaterialTheme.typography.bodySmall)
                Box(
                    Modifier.padding(top = 12.dp).size(boxDp).clip(RoundedCornerShape(8.dp)).background(Color.DarkGray)
                        .pointerInput(source) {
                            detectTransformGestures { _, pan, gestureZoom, _ ->
                                val newZoom = (zoom * gestureZoom).coerceIn(1f, 8f)
                                zoom = newZoom
                                offset = clamp(offset + pan, newZoom)
                            }
                        },
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        val scale = baseScale * zoom
                        val dw = source.width * scale
                        val dh = source.height * scale
                        val left = (boxPx - dw) / 2f + offset.x
                        val top = (boxPx - dh) / 2f + offset.y
                        drawImage(
                            image = image,
                            srcOffset = IntOffset.Zero,
                            srcSize = IntSize(source.width, source.height),
                            dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
                            dstSize = IntSize(dw.roundToInt(), dh.roundToInt()),
                        )
                        drawRect(Color.White, style = Stroke(width = 2.dp.toPx()))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val scale = baseScale * zoom
                val dw = source.width * scale
                val dh = source.height * scale
                val left = (boxPx - dw) / 2f + offset.x
                val top = (boxPx - dh) / 2f + offset.y
                val size = (boxPx / scale).roundToInt().coerceIn(1, min(source.width, source.height))
                val x = (-left / scale).roundToInt().coerceIn(0, source.width - size)
                val y = (-top / scale).roundToInt().coerceIn(0, source.height - size)
                val cropped = Bitmap.createBitmap(source, x, y, size, size)
                onCropped(BitmapIconRenderer.scaleHighQuality(cropped, 512))
            }) { Text(stringResource(R.string.action_use)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
