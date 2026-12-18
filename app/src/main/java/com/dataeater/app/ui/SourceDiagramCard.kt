package com.dataeater.app.ui

import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.dataeater.app.data.DatabaseFiles
import com.dataeater.app.data.IllustratedPacks
import com.dataeater.app.model.SourceDiagram
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private val diagramIO = Dispatchers.IO.limitedParallelism(if (Runtime.getRuntime().maxMemory() >= 384L * 1024 * 1024) 2 else 1)

private sealed interface DiagramImage {
    data object Loading : DiagramImage
    data object Unavailable : DiagramImage
    data class Ready(val bitmap: ImageBitmap, val width: Int, val height: Int, val detail: ByteArray?) : DiagramImage
}

@Composable
private fun diagramImage(reference: SourceDiagram, fullPage: Boolean, large: Boolean): State<DiagramImage> =
    produceState<DiagramImage>(DiagramImage.Loading, reference, fullPage, large) {
        value = DiagramImage.Loading
        value = withContext(diagramIO) {
            try {
                require(reference.valid())
                val bytes = IllustratedPacks.image(File(DatabaseFiles.folder(), reference.packName), reference, fullPage)
                val dimensions = IllustratedPacks.pngDimensions(bytes)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                require(bounds.outWidth == dimensions.first && bounds.outHeight == dimensions.second)
                val sample = diagramSample(bounds.outWidth, bounds.outHeight, large)
                fun decode(factor: Int) = BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
                    BitmapFactory.Options().apply { inSampleSize = factor; inScaled = false })
                val bitmap = (try { decode(sample) } catch (_: OutOfMemoryError) { decode(sample * 2) })
                    ?: error("Diagram could not be decoded.")
                DiagramImage.Ready(bitmap.asImageBitmap(), bounds.outWidth, bounds.outHeight,
                    bytes.takeIf { large && (bitmap.width < bounds.outWidth || bitmap.height < bounds.outHeight) })
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { DiagramImage.Unavailable }
            catch (_: OutOfMemoryError) { DiagramImage.Unavailable }
        }
    }

@Composable
internal fun SourceDiagrams(references: List<SourceDiagram>) {
    references.filter { it.role == "primary" }.forEach { ref -> key(ref.identity) { SourceDiagramCard(ref) } }
    val support = references.filter { it.role == "support" }
    var expanded by remember(references.map { it.identity }) { mutableStateOf(false) }
    if (support.isNotEmpty()) {
        TextButton(onClick = { expanded = !expanded }) { Text("Supporting pages (${support.size})") }
        if (expanded) support.forEach { ref -> key(ref.identity) { SourceDiagramCard(ref) } }
    }
}

@Composable
internal fun SourceDiagramCard(reference: SourceDiagram) {
    var details by remember(reference.identity) { mutableStateOf(false) }
    var open by remember(reference.identity) { mutableStateOf(false) }
    val image by diagramImage(reference, false, false)
    Column(Modifier.fillMaxWidth().padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Source diagram", style = MaterialTheme.typography.labelMedium)
        Text(reference.caption, style = MaterialTheme.typography.titleSmall)
        when (val state = image) {
            DiagramImage.Loading -> CircularProgressIndicator(Modifier.size(24.dp))
            DiagramImage.Unavailable -> Text("Diagram unavailable. Restore the original pack and storage access.", style = MaterialTheme.typography.bodySmall)
            is DiagramImage.Ready -> Image(state.bitmap, contentDescription = "Open diagram: ${reference.caption}",
                contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp, max = 240.dp).clickable { open = true })
        }
        Text(reference.citation, style = MaterialTheme.typography.bodySmall)
        if (reference.description.isNotBlank()) {
            TextButton(onClick = { details = !details }) { Text(if (details) "Hide details" else "Details") }
            if (details) Text(reference.description, style = MaterialTheme.typography.bodySmall)
        }
        if (reference.applicability.isNotBlank()) Text(reference.applicability, style = MaterialTheme.typography.bodySmall)
    }
    if (open) SourceDiagramViewer(reference) { open = false }
}

@Composable
private fun SourceDiagramViewer(reference: SourceDiagram, close: () -> Unit) {
    var fullPage by remember { mutableStateOf(false) }
    var scale by remember(fullPage) { mutableFloatStateOf(1f) }
    var offset by remember(fullPage) { mutableStateOf(Offset.Zero) }
    val whole = fullPage || reference.asset == reference.fullPageAsset
    val image by key(whole) { diagramImage(reference, whole, true) }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp)) {
                Text(reference.caption, style = MaterialTheme.typography.titleMedium)
                Text(reference.citation, style = MaterialTheme.typography.bodySmall)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { fullPage = !fullPage }) { Text(if (fullPage) "Diagram" else "Full page") }
                    TextButton(onClick = { scale = 1f; offset = Offset.Zero }) { Text("Fit") }
                    TextButton(onClick = close) { Text("Close") }
                }
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().clipToBounds(), contentAlignment = Alignment.Center) {
                    val width = constraints.maxWidth
                    val height = constraints.maxHeight
                    when (val state = image) {
                        DiagramImage.Loading -> CircularProgressIndicator()
                        DiagramImage.Unavailable -> Text("Diagram unavailable. Restore the original source pack.")
                        is DiagramImage.Ready -> if (width > 0 && height > 0) {
                            val bitmap = state.bitmap
                            val view = DiagramViewport(width, height, state.width, state.height, scale, offset.x, offset.y)
                            val latest by rememberUpdatedState(view)
                            var detail by remember(reference, bitmap) { mutableStateOf<Pair<DiagramViewport, ImageBitmap>?>(null) }
                            LaunchedEffect(reference, bitmap) {
                                val bytes = state.detail ?: return@LaunchedEffect
                                try {
                                    withContext(diagramIO) {
                                        @Suppress("DEPRECATION")
                                        val decoder = BitmapRegionDecoder.newInstance(bytes, 0, bytes.size, false)
                                        try {
                                            require(decoder.width == state.width && decoder.height == state.height)
                                            snapshotFlow { latest }.collectLatest { target ->
                                                if (target.pageWidth <= bitmap.width && target.pageHeight <= bitmap.height)
                                                    return@collectLatest
                                                delay(120)
                                                val region = target.region()
                                                val rect = Rect(region.left, region.top, region.right, region.bottom)
                                                val options = BitmapFactory.Options().apply { inSampleSize = region.sample }
                                                val rendered = decoder.decodeRegion(rect, options) ?: return@collectLatest
                                                if (latest == target) detail = target to rendered.asImageBitmap()
                                                else rendered.recycle()
                                            }
                                        } finally { decoder.recycle() }
                                    }
                                } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                                catch (_: Exception) { detail = null }
                                catch (_: OutOfMemoryError) { detail = null }
                            }
                            val sharp = detail?.takeIf { it.first == view }?.second
                            val region = sharp?.let { view.region() }
                            val paint = remember { android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG) }
                            Canvas(Modifier.fillMaxSize().semantics {
                                contentDescription = if (fullPage) "Complete source page" else "Enlarged source diagram"
                                stateDescription = (if (region != null) "Embedded detail 1/${region.sample}" else "Pack image") + " " + (scale * 100).toInt() + "%"
                            }.pointerInput(width, height, bitmap, fullPage) {
                                detectTransformGestures { center, pan, zoom, _ ->
                                    val next = (scale * zoom).coerceIn(1f, 16f)
                                    val focus = center - Offset(width / 2f, height / 2f)
                                    val moved = focus + pan + (offset - focus) * (next / scale)
                                    val target = view.copy(zoom = next, panX = moved.x, panY = moved.y)
                                    scale = next
                                    offset = Offset(target.x, target.y)
                                }
                            }) {
                                // Draw into the final screen rectangle, never magnify a screen-sized layer.
                                val dst = if (region == null) android.graphics.RectF(view.left, view.top,
                                    view.left + view.pageWidth, view.top + view.pageHeight)
                                else android.graphics.RectF(view.screenX(region.left), view.screenY(region.top),
                                    view.screenX(region.right), view.screenY(region.bottom))
                                drawIntoCanvas { canvas ->
                                    canvas.nativeCanvas.drawBitmap((sharp ?: bitmap).asAndroidBitmap(), null, dst, paint)
                                }
                            }
                        }
                    }
                }
                if (reference.applicability.isNotBlank()) Text(reference.applicability, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
