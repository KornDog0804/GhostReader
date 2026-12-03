package com.korndog.ghostreader

import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL

private data class TorrentResult(val name:String,val hash:String,val size:Long,val seeds:Int,val files:Int,val provider:String="Pirate Bay")
private val purple=Color(0xFFB784FF)

@Composable
internal fun DiscoverScreen(onMagnet:(String)->Unit) {
 var query by remember { mutableStateOf("") }
 var category by remember { mutableStateOf("0") }
 var loading by remember { mutableStateOf(false) }
 var message by remember { mutableStateOf("Search multiple indexes. Download only content you have permission to obtain.") }
 var enabledProviders by remember { mutableStateOf(setOf("Pirate Bay","Internet Archive","Knaben")) }
 var results by remember { mutableStateOf<List<TorrentResult>>(emptyList()) }
 var searchId by remember { mutableIntStateOf(0) }
 LaunchedEffect(searchId) {
  if(searchId==0) return@LaunchedEffect
  loading=true; results=emptyList()
  val term=query.trim()
  val cat=category
  val providers=enabledProviders.toList()
  var completed=0
  var failed=0
  try {
   coroutineScope {
    providers.forEach { provider ->
     launch {
      try {
       val found=withContext(Dispatchers.IO) { searchProvider(provider,term,cat) }
       results=(results+found).groupBy { it.hash.lowercase() }.values.map { matches ->
        matches.maxByOrNull { it.seeds }!!.copy(provider=matches.map { it.provider }.distinct().joinToString(", "))
       }.sortedByDescending { it.seeds }
      } catch(e:CancellationException) { throw e }
      catch(e:Exception) { failed++ }
      completed++
      message="${results.size} results • $completed/${providers.size} sources finished • $failed unavailable"
     }
    }
   }
  } finally { loading=false }
 }

 Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal=16.dp, vertical=12.dp)) {
  Text("Discover",style=MaterialTheme.typography.titleLarge,color=Color.White)
  Spacer(Modifier.height(10.dp))
  OutlinedTextField(value=query,onValueChange={query=it},label={Text("Search books and audiobooks")},singleLine=true,modifier=Modifier.fillMaxWidth())
  Row(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
   listOf("All" to "0","Audio" to "102","Books" to "601","Comics" to "602").forEach { (label,code) ->
    FilterChip(selected=category==code,onClick={category=code},label={Text(label)})
   }
  }
  Row(horizontalArrangement=Arrangement.spacedBy(4.dp)) {
   listOf("Pirate Bay","Internet Archive","Knaben").forEach { provider ->
    FilterChip(selected=provider in enabledProviders,enabled=!loading,onClick={enabledProviders=if(provider in enabledProviders) enabledProviders-provider else enabledProviders+provider},label={Text(provider)})
   }
  }
  Button(onClick={searchId++},enabled=query.isNotBlank()&&!loading&&enabledProviders.isNotEmpty(),modifier=Modifier.fillMaxWidth()) { Text(if(loading) "Searching…" else "Search") }
  Text(message,color=Color.LightGray,style=MaterialTheme.typography.bodySmall)
  Spacer(Modifier.height(8.dp))
  LazyColumn(verticalArrangement=Arrangement.spacedBy(8.dp)) {
   items(results) { item ->
    Card(colors=CardDefaults.cardColors(containerColor=Color(0xFF21192B))) {
     Column(Modifier.fillMaxWidth().padding(12.dp)) {
      Text(item.name,color=Color.White)
      Text("${"%.1f".format(item.size/1048576.0)} MB • ${item.seeds} seeders • ${item.provider}",color=Color.LightGray,style=MaterialTheme.typography.bodySmall)
      TextButton(onClick={
       onMagnet("magnet:?xt=urn:btih:${item.hash}&dn=${Uri.encode(item.name)}")
      }) { Text("Review magnet in Downloads",color=purple) }
     }
    }
   }
  }
 }
}

private fun requestJson(url:String, body:String?=null):String {
 val conn=URL(url).openConnection() as HttpURLConnection
 try {
  conn.connectTimeout=12000; conn.readTimeout=15000
  conn.setRequestProperty("Accept","application/json")
  if(body!=null) {
   conn.requestMethod="POST"; conn.doOutput=true
   conn.setRequestProperty("Content-Type","application/json")
   conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
  }
  if(conn.responseCode!=200) error("HTTP "+conn.responseCode)
  return conn.inputStream.bufferedReader().use { it.readText() }
 } finally { conn.disconnect() }
}
private fun searchProvider(provider:String,query:String,category:String):List<TorrentResult> {
 val encoded=Uri.encode(query)
 val rows=when(provider) {
  "Internet Archive" -> {
   val media=if(category=="102") "audio" else if(category=="0") "(texts OR audio)" else "texts"
   val q=Uri.encode("title:("+query+") AND mediatype:"+media)
   JSONObject(requestJson("https://archive.org/advancedsearch.php?q=$q&fl[]=title&fl[]=btih&fl[]=item_size&rows=100&output=json")).getJSONObject("response").getJSONArray("docs")
  }
  "Knaben" -> {
   val body=JSONObject().put("query",query).put("size",100).put("order_by","seeders").put("order_direction","desc").put("hide_unsafe",true).put("hide_xxx",true).put("categories",JSONArray().put(9000000))
   JSONObject(requestJson("https://api.knaben.org/v1",body.toString())).getJSONArray("hits")
  }
  else -> JSONArray(requestJson("https://apibay.org/q.php?q=$encoded&cat=$category"))
 }
 return (0 until rows.length()).mapNotNull { i ->
  val o=rows.optJSONObject(i) ?: return@mapNotNull null
  val hash=when(provider) {
   "Internet Archive" -> o.optString("btih")
   "Knaben" -> Regex("urn:btih:([a-fA-F0-9]{40})(?:&|$)").find(o.optString("magnetUrl"))?.groupValues?.get(1) ?: ""
   else -> o.optString("info_hash")
  }
  if(!hash.matches(Regex("[0-9a-fA-F]{40}")) || o.optString("id")=="0") return@mapNotNull null
  val name=if(provider=="Pirate Bay") o.optString("name") else o.optString("title")
  if(name.isBlank()) return@mapNotNull null
  val size=o.optLong(when(provider) { "Internet Archive" -> "item_size"; "Knaben" -> "bytes"; else -> "size" })
  TorrentResult(name,hash,size,o.optInt("seeders"),o.optInt("num_files"),provider)
 }
}
