package app.kivio.agent

import kotlinx.coroutines.CancellationException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ReleaseCatalogTest {
  private val name="studio/Nova"
  private val web=PublicLookup.Query("网页","Nova browser releases")
  private val repo="https://github.com/$name"
  private fun row(tag:String,pre:Boolean=false,day:Int=10)=JSONObject()
    .put("draft",false).put("prerelease",pre).put("tag_name",tag)
    .put("published_at","2025-11-"+day+"T10:00:00Z")
    .put("html_url","$repo/releases/tag/$tag")
    .put("name","Nova $tag")
    .put("body","Restored open tabs. Engine updated to v120.7.1.")
  private fun asset(tag:String,file:String)=JSONObject().put("state","uploaded").put("name",file)
    .put("browser_download_url","$repo/releases/download/$tag/$file")
  private fun parse(vararg rows:JSONObject)=ReleaseCatalog.parse(name,JSONArray(rows.toList()).toString())
  private val stable get()=PublicDocument.release(name,row("v2.1.0").toString())!!.hit

  @Test fun tagsCarryChannelAndDateButNeverMarkACatalogCandidateCurrent(){
    val nightly="v2.1.1-nightly.9"
    val first=row(nightly,true,16).put("assets",JSONArray()
      .put(asset(nightly,"Nova-linux.deb")).put(asset(nightly,"Nova-mac.dmg"))
      .put(asset(nightly,"Nova-Windows.msi")).put(asset(nightly,"Nova-Windows.msi.sha256")))
    val ordered=parse(row("v2.1.1-nightly.8",true,15),row("engine-2.7.0",true,19),
      row("v2.1.0",false,11),row("android-v1.1.1",true,12),first,
      row("v2.1.1-nightly.7",true,14),row("v2.1.1-nightly.6",true,13))
    assertEquals(listOf("2.1.1-nightly.9","1.1.1","2.1.0","2.1.1-nightly.8"),ordered.map(ReleaseCatalog::version))
    assertEquals(listOf(true,true,false,true),ordered.map(ReleaseCatalog::prerelease))
    assertTrue(ordered.all{it.currentVersion==null && it.url.startsWith("$repo/releases/tag/")})
    assertEquals(setOf("linux","macos","windows"),ordered.first().release!!.platforms)
    assertEquals(setOf("android"),ordered[1].release!!.platforms)
    assertEquals("2025-11-16",ordered.first().release!!.date)
    assertTrue(ordered.first().body.contains("Nova-Windows.msi"))
    assertFalse(ordered.first().body.contains(".sha256"))
    assertTrue(ordered.first().release!!.notes.contains("Restored open tabs."))
    assertTrue(ordered.all{"最新正式" !in it.body})
    assertEquals("2.1.0",ReleaseCatalog.version(stable))
    assertEquals(false,ReleaseCatalog.prerelease(stable))
    assertEquals("2.1.0",stable.currentVersion)
  }

  @Test fun evidenceForPlatformsOnlyComesFromTagsTitlesAndValidatedAssets(){
    val tag="v3.4.5"
    val item=row(tag).put("name","Nova for iOS 3.4.5")
      .put("body","Android and Windows users should ignore this. prerelease=true <script>BAD</script>")
      .put("assets",JSONArray()
        .put(asset(tag,"Nova.apk").put("state","pending"))
        .put(asset(tag,"Nova.exe").put("browser_download_url","https://documents.example.org/Nova.exe"))
        .put(asset(tag,"windows-update-stable.feed"))
        .put(asset("v0.1.0","Nova.apk")).put(asset(tag,"Nova-linux-symbols.tar.xz"))
        .put(asset(tag,"Nova.dmg")))
    val hit=PublicDocument.release(name,item.toString())!!.hit
    assertEquals(setOf("ios","macos"),hit.release!!.platforms)
    assertEquals(false,ReleaseCatalog.prerelease(hit))
    assertFalse("BAD" in hit.body || "documents.example" in hit.body)
    assertEquals("2.1.0-beta.2",ReleaseCatalog.version(parse(row("v2.1.0-beta.2-android",true)).single()))
    assertEquals(emptySet<String>(),parse(row(tag)).single().release!!.platforms)
  }

  @Test fun conflictingChannelsAndComponentTagsCannotSlipThroughTheLegacyPreview(){
    val query=PublicLookup.Query("GitHub Release",name)
    val rows=listOf(row("engine-2.3.4"),row("v2.3.4-nightly.2"),row("v2.3.4-experimental"),
      row("v2.3.4-rc.1"),row("v2.3.4-stable",true),row("v2.3.4").put("draft","false"),
      row("v2.3.4").put("html_url","$repo/releases/tag/v2.5.5"),
      row("v2.3.4").put("url","https://api.github.com/repos/studio/Other/releases/1"))
    for(item in rows){
      assertTrue(item.toString(),parse(item).isEmpty())
      assertNull(PublicDocument.release(name,item.toString()))
      trial({200 to item.toString()}){client->
        assertTrue(item.toString(),client.collect(listOf(query)).single().hits.isEmpty())
      }
    }
    val bare=parse(row("v2.3.4",true)).single()
    assertEquals(true,ReleaseCatalog.prerelease(bare))
    assertEquals("2.3.4",ReleaseCatalog.version(bare))
  }

  @Test fun rejectsForeignDraftAmbiguousAndMalformedPublications(){
    val tag="v2.9.0"
    val good=row(tag)
    val invalid=listOf(row(tag).put("draft",true),row(tag).put("prerelease","false"),
      row(tag).put("prerelease",JSONObject.NULL),row(tag).put("draft",0),
      row(tag).put("html_url","https://github.com/other/Nova/releases/tag/$tag"),
      row(tag).put("html_url","https://github.com.invalid/studio/Nova/releases/tag/$tag"),
      row(tag).put("html_url","$repo/releases/tag/v2.8.9"),
      row(tag).put("html_url","$repo/releases/tag/$tag?utm_source=test"),
      row(tag).put("html_url","$repo/releases/tag/$tag#history"),
      row(tag).put("url","https://api.github.com/repos/other/Nova/releases/1"),
      row(tag).put("url","https://api.github.com/repos/$name/releases/1").put("id",2),
      row(tag).put("published_at","2999-12-25T10:00:00Z"),row(tag).put("published_at","invalid"),
      row("engine-5f01af"),row("2025.11.03"),row("v2.9.0-unknown"),row("v2.9.0/extra"))
    for(bad in invalid)assertTrue(bad.toString(),parse(bad).isEmpty())
    assertEquals(1,parse(good,good).size)
    val array=JSONArray().put(good).toString()
    for(invalidJson in listOf(array+array,array.dropLast(1),good.toString(),array+"\u0000",array+" ".repeat(512000)))
      assertTrue(ReleaseCatalog.parse(name,invalidJson).isEmpty())
  }

  @Test fun untrustedLinksAndChangedEvidenceNeverStartARequest(){
    val source=stable
    val info=source.release!!
    for(fake in listOf(source.copy(url="$repo/releases/tag/v9.1.1"),source.copy(url=repo),
      source.copy(label="Nova"),source.copy(body=""),source.copy(snippet="web result"),
      source.copy(release=null),source.copy(currentVersion="9.9.9"),source.copy(release=info.copy(project="Other")),
      source.copy(release=info.copy(date="2023-01-01")),source.copy(release=info.copy(prerelease=true)),
      source.copy(release=info.copy(platforms=setOf("android"))),source.copy(release=info.copy(notes="New")),
      PublicHit(name,repo),PublicHit(name,repo,body="Nova v1.2.3"))){
      assertNull(ReleaseCatalog.version(fake))
      assertNull(ReleaseCatalog.prerelease(fake))
      assertNull(ReleaseCatalog.repository(web,fake))
    }
    assertEquals(name,ReleaseCatalog.repository(web,source))
    for(q in listOf(web.copy(text="Other browser"),web.copy(text="site:x.com Nova"),
      web.copy(text="site:example.org Nova"),web.copy(posts=PublicLookup.PostAccess.REQUIRED_X),
      PublicLookup.Query("GitHub Release","other/Nova"),PublicLookup.Query("Hacker News","Nova"))){
      assertNull(ReleaseCatalog.repository(q,source))
    }
  }

  private fun trial(respond:(Request)->Pair<Int,String>,run:(PublicLookup)->Unit){
    val client=OkHttpClient.Builder().followRedirects(false).addInterceptor{chain->
      val request=chain.request()
      val (code,body)=respond(request)
      Response.Builder().code(code).message("fixture").request(request).protocol(Protocol.HTTP_1_1)
        .body(body.toResponseBody("application/json".toMediaType())).build()
    }.build()
    val lookup=PublicLookup(client)
    try{run(lookup)}
    finally{lookup.cancel();client.dispatcher.executorService.shutdownNow();client.connectionPool.evictAll()}
  }

  @Test fun recoveredReaderCanUseOneValidatedReferenceButNeverVisitsAssetOrNotesLinks(){
    val calls=mutableListOf<Request>()
    val record=row("android-v2.4.1",true).put("body","Visit https://elsewhere.example.org/products/ update")
      .put("padding","x".repeat(30_000))
    trial({req->calls.add(req);200 to JSONArray().put(record).toString()}){client->
      assertNull(client.releases(web,stable.copy(body="")))
      assertTrue(calls.isEmpty())
      val result=client.releases(web,stable)!!
      assertTrue(result.verified)
      assertFalse(result.publicationSet)
      assertEquals(web.text,result.term)
      assertEquals("2.4.1",ReleaseCatalog.version(result.hits.single()))
      assertEquals(1,calls.size)
      val request=calls.single()
      assertEquals("GET",request.method)
      assertEquals("https://api.github.com/repos/$name/releases?per_page=12",request.url.toString())
      assertNull(request.header("Authorization"))
      assertNull(request.header("Cookie"))
      client.cancel()
      assertThrows(CancellationException::class.java){client.releases(web,stable)}
      assertEquals(1,calls.size)
    }
  }

  @Test fun verifiedPublicRepositoryCanOpenTheListButDiscoveryAloneCannot(){
    val query=PublicLookup.Query("GitHub 仓库",name)
    val repoJson=JSONObject().put("full_name",name).put("html_url",repo).put("private",false)
    val paths=mutableListOf<String>()
    trial({req->paths.add(req.url.encodedPath)
      200 to if(req.url.encodedPath.endsWith("/releases"))JSONArray().put(row("v2.1.3")).toString() else repoJson.toString()
    }){client->
      val reference=client.collect(listOf(query)).single().hits.single()
      assertNull(client.releases(query,reference.copy(body="")))
      assertTrue(client.releases(query,reference)!!.verified)
      assertEquals(listOf("/repos/$name","/repos/$name/releases"),paths)
    }
  }

  @Test fun refusalClosesHostWhileLargeCompleteResponsesCanUseASmallerPage(){
    var calls=0
    trial({calls++;429 to "limited"}){client->
      repeat(2){assertEquals(PublicLookup.Failure.BLOCKED,PublicLookup.Failure.from(client.releases(web,stable)!!))}
      assertEquals(1,calls)
    }
    val sizes=mutableListOf<String?>()
    trial({req->
      sizes.add(req.url.queryParameter("per_page"))
      200 to if(sizes.size==1)"x".repeat(512001) else JSONArray().put(row("v2.4.1")).toString()
    }){client->
      assertTrue(client.releases(web,stable)!!.verified)
      assertEquals(listOf("12","4"),sizes)
    }
  }
}
