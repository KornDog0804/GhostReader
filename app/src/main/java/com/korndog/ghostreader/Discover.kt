/*
MIT License

Copyright (c) 2026 Prajwal Chapagain

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
*/
package com.korndog.ghostreader

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject
import java.net.URL
import java.net.URLEncoder

// Adapted from Prajwalch TorrentSearch InternetArchive provider (MIT).
private data class ArchiveHit(val title:String,val magnet:String,val identifier:String,val provider:String="Internet Archive")
private suspend fun archiveSearch(query:String, audio:Boolean):List<ArchiveHit> = withContext(Dispatchers.IO) {
 val term="title:("+query.replace(Regex("[^\\p{L}\\p{N} ]")," ")+") AND mediatype:"+(if(audio) "audio" else "texts")+" AND (licenseurl:* OR rights:publicdomain)"
 val url="https://archive.org/advancedsearch.php?q="+URLEncoder.encode(term,"UTF-8")+"&fl[]=title&fl[]=identifier&fl[]=btih&rows=100&output=json"
 val conn=URL(url).openConnection().apply { connectTimeout=15000; readTimeout=20000 }
 val docs=JSONObject(conn.getInputStream().bufferedReader().use { it.readText() }).getJSONObject("response").getJSONArray("docs")
 (0 until docs.length()).mapNotNull { i ->
  val d=docs.getJSONObject(i)
  val hash=d.optString("btih").trim()
  if(!hash.matches(Regex("[a-fA-F0-9]{40}"))) null else ArchiveHit(d.optString("title"),"magnet:?xt=urn:btih:"+hash,d.optString("identifier"))
 }
}

private suspend fun torznabSearch(endpoint:String,query:String,audio:Boolean):List<ArchiveHit> = withContext(Dispatchers.IO) {
 val uri=android.net.Uri.parse(endpoint)
 require(uri.scheme=="https") {"Provider must use HTTPS"}
 val url=uri.buildUpon().appendQueryParameter("t","search").appendQueryParameter("q",query).appendQueryParameter("cat",if(audio) "3030" else "7000").build().toString()
 val conn=URL(url).openConnection().apply { connectTimeout=15000; readTimeout=20000 }
 val parser=android.util.Xml.newPullParser()
 parser.setFeature(org.xmlpull.v1.XmlPullParser.FEATURE_PROCESS_NAMESPACES,true)
 val hits=mutableListOf<ArchiveHit>()
 conn.getInputStream().use { stream ->
  parser.setInput(stream,null)
  var title=""; var magnet=""; var inside=false
  while(parser.eventType!=org.xmlpull.v1.XmlPullParser.END_DOCUMENT){
   if(parser.eventType==org.xmlpull.v1.XmlPullParser.START_TAG){
    when(parser.name){
     "item" -> {inside=true; title=""; magnet=""}
     "title" -> if(inside) title=parser.nextText()
     "link" -> if(inside){val link=parser.nextText();if(link.startsWith("magnet:?")) magnet=link}
     "attr" -> if(inside && parser.getAttributeValue(null,"name")=="magneturl") magnet=parser.getAttributeValue(null,"value").orEmpty()
     "enclosure" -> if(inside){val link=parser.getAttributeValue(null,"url").orEmpty();if(link.startsWith("magnet:?")) magnet=link}
    }
   } else if(parser.eventType==org.xmlpull.v1.XmlPullParser.END_TAG && parser.name=="item"){
    if(magnet.startsWith("magnet:?xt=urn:btih:",true)) hits.add(ArchiveHit(title,magnet,"",uri.host ?: "Torznab"))
    inside=false
   }
   parser.next()
  }
 }
 hits
}

@Composable
internal fun DiscoverScreen(onMagnet:(String)->Unit) {
 val context=androidx.compose.ui.platform.LocalContext.current
 val prefs=remember { context.getSharedPreferences("embedded_search",0) }
 var endpoints by remember { mutableStateOf(prefs.getString("endpoints","").orEmpty()) }
 var settings by remember { mutableStateOf(false) }
 var query by remember { mutableStateOf("") }
 var audio by remember { mutableStateOf(false) }
 var results by remember { mutableStateOf(emptyList<ArchiveHit>()) }
 var busy by remember { mutableStateOf(false) }
 var message by remember { mutableStateOf("") }
 val scope=rememberCoroutineScope()
 Column(Modifier.fillMaxSize().statusBarsPadding().padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
  Text("Discover",style=MaterialTheme.typography.titleLarge)
  Text("Multi-provider search • authorized downloads only")
 TextButton(onClick={settings=!settings}) { Text("Configure Torznab providers") }
 if(settings){
  OutlinedTextField(value=endpoints,onValueChange={endpoints=it; prefs.edit().putString("endpoints",it).apply()},label={Text("HTTPS Torznab API URLs, one per line")},modifier=Modifier.fillMaxWidth(),maxLines=3)
 }
  OutlinedTextField(value=query,onValueChange={query=it},label={Text("Title or author")},singleLine=true,modifier=Modifier.fillMaxWidth())
  Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
   FilterChip(selected=!audio,onClick={audio=false},label={Text("Books / comics")})
   FilterChip(selected=audio,onClick={audio=true},label={Text("Audiobooks")})
  }
  Button(enabled=!busy && query.isNotBlank(),onClick={
   val q=query.trim(); val a=audio
   busy=true; results=emptyList(); message=""
   scope.launch {
    try {
     val sources=endpoints.lines().map{it.trim()}.filter{it.isNotEmpty()}.distinct()
     val responses=supervisorScope {
      (listOf(async { runCatching { archiveSearch(q,a) } }) + sources.map { endpoint -> async { runCatching { torznabSearch(endpoint,q,a) } } }).awaitAll()
     }
     results=responses.flatMap{it.getOrDefault(emptyList())}.distinctBy{it.magnet.substringBefore("&").lowercase()}
     val failed=responses.count{it.isFailure}
     message="${results.size} results • ${responses.size-failed}/${responses.size} providers responded"
    }
    catch(e:CancellationException){throw e}
    catch(e:Exception){message="Search failed: "+(e.message ?: "Network error")}
    finally {busy=false}
   }
  },modifier=Modifier.fillMaxWidth()){Text(if(busy) "Searching..." else "Search")}
  if(message.isNotBlank()) Text(message)
  LazyColumn(Modifier.weight(1f)) {
   items(results){hit ->
    TextButton(onClick={onMagnet(hit.magnet)},modifier=Modifier.fillMaxWidth()){Text(hit.title+" • "+hit.provider)}
   }
  }
  Text("Search adapted from Prajwalch TorrentSearch (MIT).",style=MaterialTheme.typography.bodySmall)
 }
}
