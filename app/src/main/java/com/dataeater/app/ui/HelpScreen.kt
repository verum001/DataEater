package com.dataeater.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HelpScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var page by rememberSaveable { mutableStateOf<String?>(null) }
    val back = { if (page != null) page = null else onBack() }
    BackHandler(onBack = back)
    val pages = listOf("Packs", "Models", "Create pack", "Benchmark", "Privacy", "Changelog", "Version")
    Scaffold(
        modifier = Modifier.statusBarsPadding().navigationBarsPadding(),
        topBar = { TopAppBar(title = { Text(page ?: "Help") }, navigationIcon = {
            IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
        }) },
    ) { padding ->
        if (page == null) {
            Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState())) {
                pages.forEach { title ->
                    ListItem(headlineContent = { Text(title) }, modifier = Modifier.clickable { page = title })
                    HorizontalDivider()
                }
            }
        } else {
            val text = when (page) {
                "Packs" -> "Choose a pack below the chat box. None returns to ordinary chat. Settings → Pack settings lists installed packs. Download packs opens the online catalogue directly. You can also install the bundled File sorter offline, import a pack or create one.\n\nFile sorter: choose a source (Downloads by default) and press Start. The selected local model reviews all eligible PDFs, using offline OCR when needed. Review up to 15 suggestions and Confirm checked changes. Sorted folders keep their structure; other sources move approved files into Sorted subfolders. Scan next continues this session. A new chat starts fresh review progress. Changes require confirmation; existing files are never intentionally overwritten.\n\nLarge files and folder limits are reported. First-page reading can miss details; check proposed names. Pause / Stop interrupts between native tasks. Keep the app visible if the phone pauses inference in the background."
                "Models" -> "Settings → Model settings lists installed models, downloads, AI connection and reply settings. Tap a model or its checkbox to load it. Download models offers Recommended and All Hugging Face results. Compatibility and memory estimates do not guarantee answer quality.\n\nOn-device models work offline. Optional OpenRouter requires a key and separate sharing choices."
                "Create pack" -> "Settings → Pack settings → Create pack. Name it, choose files and tap Create. Optional offline OCR reads scanned PDF pages. Quality reports flag pages and changes needing review; verify numbers, units and warnings against originals.\n\nEncrypt protects a private document pack. Keep a secure backup of its creator key; the vault also generates Unlock Codes. Uninstalling the app removes keys stored only there.\n\nImprove with local AI lets you choose an installed model to index headings from extracted text. The source stays on your phone.\n\nFor image descriptions, use Optimise with LLM with one readable PDF and Encrypt off. Prepare one ZIP with likely drawings and neighbouring pages, or enable Include all eligible page images. Large ZIPs may exceed your AI service’s upload limit. It contains unencrypted source material. Nothing is sent automatically. Ask an AI with image and ZIP support to follow LLM_PROMPT.txt. Choose its reply ZIP on this phone, then Continue after optimisation. Keep the app data until you finish. Illustrated packs cannot be encrypted."
                "Benchmark" -> "Settings → Start benchmark compares selected models using your questions and optional document packs. Results include timings, answers and optional ratings. Download or Share exports selected reports. Reports can contain private questions and document text."
                "Privacy" -> "Local AI, OCR and pack tools run on the phone. Model downloads contact Hugging Face; pack downloads contact GitHub. OpenRouter sends selected online messages to its service and provider; document excerpts need separate sharing approval.\n\nPack definitions and AI replies cannot install code or grant permissions. File changes require your confirmation."
                "Changelog" -> remember { context.assets.open("changelog.txt").bufferedReader().use { it.readText() } }
                else -> {
                    val info = remember { context.packageManager.getPackageInfo(context.packageName, 0) }
                    "DataEater ${info.versionName}\n\nSupport development:\nUQAqSy48X0txj_-5qCU0HLP_N-hail6_bLUfgSbt44xWElr8\n(send GRAM on TON blockchain)"
                }
            }
            Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
                androidx.compose.foundation.text.selection.SelectionContainer { Text(text, style = MaterialTheme.typography.bodyLarge) }
            }
        }
    }
}
