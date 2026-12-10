package com.dataeater.app.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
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

private sealed interface DiagramImage {
    data object Loading : DiagramImage
    data object Unavailable : DiagramImage
    data class Ready(val bitmap: ImageBitmap) : DiagramImage
}

@Composable
private fun diagramImage(reference: SourceDiagram, fullPage: Boolean, large: Boolean): State<DiagramImage> =
    produceState<DiagramImage>(DiagramImage.Loading, reference, fullPage, large) {
        value = DiagramImage.Loading
        value = withContext(Dispatchers.IO) {
            try {
                require(reference.valid())
                val bytes = IllustratedPacks.image(File(DatabaseFiles.folder(), reference.packName), reference, fullPage)
                val dimensions = IllustratedPacks.pngDimensions(bytes)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                require(bounds.outWidth == dimensions.first && bounds.outHeight == dimensions.second)
                val target = if (large) 2400 else 960
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / sample > target) sample *= 2
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                    ?: error("Diagram could not be decoded.")
                DiagramImage.Ready(bitmap.asImageBitmap())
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
    val image by diagramImage(reference, fullPage, true)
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
                    val width = constraints.maxWidth.toFloat(); val height = constraints.maxHeight.toFloat()
                    val transforms = rememberTransformableState { zoom, pan, _ ->
                        scale = (scale * zoom).coerceIn(1f, 6f)
                        val next = offset + pan
                        val dx = width * (scale - 1f) / 2; val dy = height * (scale - 1f) / 2
                        offset = Offset(next.x.coerceIn(-dx, dx), next.y.coerceIn(-dy, dy))
                    }
                    when (val state = image) {
                        DiagramImage.Loading -> CircularProgressIndicator()
                        DiagramImage.Unavailable -> Text("Diagram unavailable. Restore the original source pack.")
                        is DiagramImage.Ready -> Image(state.bitmap, contentDescription = if (fullPage) "Complete source page" else "Enlarged source diagram",
                            contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().transformable(transforms).graphicsLayer {
                                scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y
                            })
                    }
                }
                if (reference.applicability.isNotBlank()) Text(reference.applicability, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
