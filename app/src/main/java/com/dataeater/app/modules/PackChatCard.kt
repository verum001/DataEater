package com.dataeater.app.modules

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.dataeater.app.ui.theme.DataEaterButton

/** One renderer for every pack's declarative start card. */
@Composable
fun PackChatCard(card: PackUi.Card, enabled: Boolean, onCommand: (String) -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(card.title, style = MaterialTheme.typography.titleLarge)
            Text(card.text)
            card.buttons.forEach { button ->
                DataEaterButton(onClick = { onCommand(button.command) }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                    Text(button.label)
                }
            }
        }
    }
}
