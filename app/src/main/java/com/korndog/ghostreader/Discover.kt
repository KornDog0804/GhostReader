package com.korndog.ghostreader

import android.content.Intent
import android.content.ComponentName
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Composable
internal fun DiscoverScreen(onMagnet:(String)->Unit) {
 val context=LocalContext.current
 val clipboard=androidx.compose.ui.platform.LocalClipboardManager.current
 var message by remember { mutableStateOf("") }
 var magnet by remember { mutableStateOf("") }
 Column(Modifier.fillMaxSize().statusBarsPadding().padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
  Text("Discover",style=MaterialTheme.typography.titleLarge)
  Text("Search using your installed TorrentSearch app. Select an authorized torrent and open its magnet with GhostReader.")
  Button(onClick={
   try {
    context.startActivity(Intent(Intent.ACTION_MAIN).apply {
     component=ComponentName("com.prajwalch.torrentsearch","com.prajwalch.torrentsearch.ui.main.MainActivity")
     addCategory(Intent.CATEGORY_LAUNCHER)
     addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    })
    message=""
   } catch(e:Exception) { message="Could not open TorrentSearch. Check that the official app is installed." }
  },modifier=Modifier.fillMaxWidth()) { Text("Open TorrentSearch") }
  OutlinedButton(onClick={magnet=clipboard.getText()?.text?.trim().orEmpty()},modifier=Modifier.fillMaxWidth()) { Text("Paste magnet from TorrentSearch") }
  OutlinedTextField(value=magnet,onValueChange={magnet=it},label={Text("Magnet link")},modifier=Modifier.fillMaxWidth().height(112.dp),maxLines=3)
  Button(enabled=magnet.startsWith("magnet:?xt=urn:btih:",true),onClick={onMagnet(magnet.trim())},modifier=Modifier.fillMaxWidth()) { Text("Review magnet in Downloads") }
  if(message.isNotEmpty()) Text(message)
 }
}
