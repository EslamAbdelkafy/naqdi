package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.AttachmentModel
import com.example.platform.AttachmentCodec
import com.example.ui.i18n.Strings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private sealed interface DecodedAttachmentState {
    data object Loading : DecodedAttachmentState
    data class ImageReady(val bitmap: Bitmap) : DecodedAttachmentState
    data object DocumentOrUnavailable : DecodedAttachmentState
}

@Composable
fun AttachmentViewerDialog(
    attachments: List<AttachmentModel>,
    initialIndex: Int,
    lang: String,
    onLoadAttachmentData: suspend (AttachmentModel) -> String = { it.data },
    onShare: (AttachmentModel) -> Unit,
    onDismiss: () -> Unit
) {
    if (attachments.isEmpty()) return
    var index by remember { mutableIntStateOf(initialIndex.coerceIn(0, attachments.lastIndex)) }
    var scale by remember { mutableFloatStateOf(1f) }
    val transformState = rememberTransformableState { zoomChange, _, _ ->
        scale = (scale * zoomChange).coerceIn(1f, 4f)
    }

    val current = attachments[index]
    val isPdfByMime = current.mime.contains("pdf", ignoreCase = true) ||
        current.data.startsWith("data:application/pdf", ignoreCase = true)
    val decodedState by produceState<DecodedAttachmentState>(
        initialValue = if (isPdfByMime) DecodedAttachmentState.DocumentOrUnavailable else DecodedAttachmentState.Loading,
        key1 = current.id,
        key2 = current.data
    ) {
        if (isPdfByMime) {
            value = DecodedAttachmentState.DocumentOrUnavailable
        } else {
            value = DecodedAttachmentState.Loading
            val resolvedData = current.data.ifEmpty { onLoadAttachmentData(current) }
            if (resolvedData.isBlank() || resolvedData.startsWith("data:application/pdf", ignoreCase = true)) {
                value = DecodedAttachmentState.DocumentOrUnavailable
            } else {
                val bmp = withContext(Dispatchers.Default) {
                    AttachmentCodec.decodeSampledBitmapFromDataUrl(
                        dataUrl = resolvedData,
                        maxDimension = AttachmentCodec.MAX_VIEWER_IMAGE_DIMENSION
                    )
                }
                value = if (bmp != null) {
                    DecodedAttachmentState.ImageReady(bmp)
                } else {
                    DecodedAttachmentState.DocumentOrUnavailable
                }
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = Color(0xF00B110E)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = Strings.close(lang), tint = Color.White)
                    }
                    Text(
                        text = "${index + 1}/${attachments.size} — ${current.name}",
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                    )
                    Row {
                        if (!isPdfByMime && decodedState is DecodedAttachmentState.ImageReady) {
                            IconButton(onClick = { scale = (scale - 0.5f).coerceAtLeast(1f) }) {
                                Icon(Icons.Default.ZoomOut, contentDescription = "Zoom out", tint = Color.White)
                            }
                            IconButton(onClick = { scale = (scale + 0.5f).coerceAtMost(4f) }) {
                                Icon(Icons.Default.ZoomIn, contentDescription = "Zoom in", tint = Color.White)
                            }
                        }
                        IconButton(onClick = { onShare(current) }) {
                            Icon(Icons.Default.Share, contentDescription = Strings.share(lang), tint = Color.White)
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    when (val state = decodedState) {
                        DecodedAttachmentState.Loading -> {
                            CircularProgressIndicator(color = Color.White)
                        }
                        DecodedAttachmentState.DocumentOrUnavailable -> {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(Icons.Default.PictureAsPdf, contentDescription = null, tint = Color.White, modifier = Modifier.size(64.dp))
                                Text(
                                    text = current.name,
                                    color = Color.White,
                                    style = MaterialTheme.typography.titleMedium
                                )
                                NaqdiPrimaryButton(
                                    text = Strings.tr(lang, "مشاركة / فتح الملف", "Open / Share File"),
                                    onClick = { onShare(current) }
                                )
                            }
                        }
                        is DecodedAttachmentState.ImageReady -> {
                            Image(
                                bitmap = state.bitmap.asImageBitmap(),
                                contentDescription = current.name,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer(scaleX = scale, scaleY = scale)
                                    .transformable(state = transformState)
                            )
                        }
                    }
                }

                if (attachments.size > 1) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)
                    ) {
                        NaqdiSecondaryButton(
                            text = Strings.tr(lang, "السابق", "Previous"),
                            onClick = {
                                scale = 1f
                                index = if (index > 0) index - 1 else attachments.lastIndex
                            },
                            textColor = Color.White
                        )
                        NaqdiSecondaryButton(
                            text = Strings.tr(lang, "التالي", "Next"),
                            onClick = {
                                scale = 1f
                                index = if (index < attachments.lastIndex) index + 1 else 0
                            },
                            textColor = Color.White
                        )
                    }
                }
            }
        }
    }
}
