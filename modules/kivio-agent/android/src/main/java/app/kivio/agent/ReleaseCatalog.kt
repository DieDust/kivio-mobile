package app.kivio.agent

import java.time.Instant
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.jsoup.Jsoup

/** A release list is a set of published records, not a "latest" verdict.
 * The model can select a link from the preceding read, never a repository
 * string, alternate host or download URL from the page. */
internal object ReleaseCatalog {
  private const val MARK="GitHub Release"
  private const val LATEST="GitHub 最新正式发布"
  private val platforms=mapOf(
    "android" to setOf("android","apk","aab"),
    "ios" to setOf("ios","ipados","iphone","ipa"),
    "macos" to setOf("macos","darwin","mac","osx","dmg"),
    "windows" to setOf("windows","win","win32","win64","msi","msix","exe"),
    "linux" to setOf("linux","deb","rpm","appimage","flatpak"),
    "desktop" to setOf("desktop")
  )
  private val words=Regex("[a-z0-9]+")
  private fun platforms(text:String):Set<String>{
    val terms=words.findAll(text.lowercase()).map{it.value}.toSet()
    return platforms.filterValues{it.any(terms::contains)}.keys
  }

  private val number=Regex("""(?<![a-z0-9.])v?\d{1,8}(?:\.\d{1,8}){1,3}(?![a-z0-9]|\.\d)""",RegexOption.IGNORE_CASE)
  private val channel=Regex("""[-.](nightly|canary|preview|alpha|beta|rc|dev|snapshot|experimental|stable)(?:[-.]?\d{1,8})?(?:\+[a-z0-9.-]{1,24})?""",RegexOption.IGNORE_CASE)
  private val platformPart=platforms.values.flatten().toSet()
  internal fun versionOf(tag:String,project:String,prerelease:Boolean):String?{
    val match=number.find(tag)?:return null
    val core=ReleaseEvidence.versions(match.value).singleOrNull()?:return null
    val prefix=tag.take(match.range.first).trimEnd('-','_').lowercase()
    if(prefix.isNotEmpty() && prefix !in platformPart && prefix!="release" && !project.equals(prefix,true))return null
    var suffix=tag.drop(match.range.last+1)
    // Strip only explicit platform identifiers. Unknown identifiers, engine
    // hashes and dependency versions in the title or notes are not app tags.
    val last=suffix.substringAfterLast('-').substringAfterLast('_').lowercase()
    if(last in platformPart && suffix.length>last.length)suffix=suffix.dropLast(last.length+1)
    if(suffix.isEmpty())return core
    val channelName=channel.matchEntire(suffix)?.groupValues?.get(1)?:return null
    // GitHub's prerelease flag and an explicit channel in the tag must
    // agree. A publisher may still mark a bare numeric tag as a preview.
    if(channelName.equals("stable",true)==prerelease)return null
    return core+suffix
  }

  /** Recover typed fields only from our own record header corroborated by
   * the public link, project and publication date. A heading or a release
   * note claiming "prerelease=false" is never used as metadata. */
  private data class Record(val name:String,val version:String,val prerelease:Boolean)
  private fun record(hit:PublicHit):Record?{
    val metadata=hit.release?:return null
    if(hit.snippet.isNotBlank() || hit.body.substringBefore('\n')!=hit.label)return null
    val fields=hit.label.split(" · ")
    if(fields.size !in 4..5)return null
    val (name,kind,tag,time)=fields
    val latest=kind==LATEST && fields.size==4
    if(!latest && (kind!=MARK || fields.size!=5))return null
    val pre=metadata.prerelease?:return null
    if(if(latest)pre else fields[4]!="prerelease=$pre")return null
    if(metadata.project!=name.substringAfterLast('/') || metadata.date!=time.substringBefore('T'))return null
    val source=hit.body.lines().drop(1)
    if(metadata.notes.isNotEmpty() && source.lastOrNull()!=metadata.notes)return null
    val evidence=if(metadata.notes.isEmpty())source else source.dropLast(1)
    if(metadata.platforms!=platforms(tag+" "+evidence.joinToString(" ")))return null
    val publication=PublicDocument.publication(name,tag,hit.url,time,pre)?:return null
    if(publication.time.toString()!=time)return null
    val version=versionOf(tag,metadata.project,pre)?:return null
    if(latest && hit.currentVersion!=version || !latest && hit.currentVersion!=null)return null
    return Record(name,version,pre)
  }
  fun version(hit:PublicHit):String?=record(hit)?.version
  fun prerelease(hit:PublicHit):Boolean?=record(hit)?.prerelease

  fun repository(query:PublicLookup.Query,source:PublicHit):String?{
    if(query.source !in setOf("网页","GitHub","GitHub 仓库","GitHub Release") ||
       !PublicLookup.valid(query.source,query.text) || query.posts==PublicLookup.PostAccess.REQUIRED_X ||
       PublicWeb.isPostQuery(query.text) || source.body.isBlank() || source.snippet.isNotBlank())return null
    val ref=record(source)
    val name=if(ref!=null)ref.name else {
      val link=PublicDocument.url(source.url)?:return null
      if(link.host!="github.com" || link.pathSegments.size!=2 || source.release!=null || source.currentVersion!=null)return null
      val repo=link.pathSegments.joinToString("/")
      if(source.url!="https://github.com/$repo" || source.label.substringBefore(" · ")!=repo ||
         source.body!="$repo · GitHub 仓库\n"+source.label)return null
      repo
    }
    if(!PublicLookup.valid("GitHub Release",name))return null
    if(query.source=="GitHub 仓库" || query.source=="GitHub Release")
      return name.takeIf{it.equals(query.text,true)}
    return name.takeIf{PublicDocument.sameRepository(query.text,source,it)}
  }

  private val artifact=Regex("""[a-zA-Z0-9._+-]{1,110}""")
  private val auxiliary=Regex("""(?:^|[-_.])(?:symbols?|source|src|debug|checksums?|sha\d+|sig|txt|json|xml|feed|manifest|yml|yaml|blockmap)(?:[-_.]|$)""",RegexOption.IGNORE_CASE)
  private fun assets(row:JSONObject,name:String,tag:String):Map<String,String>{
    val result=linkedMapOf<String,String>()
    val entries=row.optJSONArray("assets")?:return result
    for(i in 0 until minOf(120,entries.length())){
      val asset=entries.optJSONObject(i)?:continue
      val file=asset.opt("name") as? String?:continue
      if(asset.opt("state")!="uploaded" || !artifact.matches(file) || auxiliary.containsMatchIn(file))continue
      val raw=asset.opt("browser_download_url") as? String?:continue
      val link=raw.toHttpUrlOrNull()?:continue
      if(!link.isHttps || link.host!="github.com" || link.port!=443 || link.query!=null || link.fragment!=null ||
         link.username.isNotEmpty() || link.password.isNotEmpty() || raw!=link.toString() ||
         !link.pathSegments.take(2).joinToString("/").equals(name,true) ||
         link.pathSegments.drop(2)!=listOf("releases","download",tag,file))continue
      val targets=platforms(file)
      val platform=(if(targets.size>1)targets-"desktop" else targets).singleOrNull()?:continue
      if((result[platform]?.length?:Int.MAX_VALUE)>file.length)result[platform]=file
    }
    return result
  }
  private val urls=Regex("""(?:https?://|www\.)\S+|\b[a-f0-9]{16,64}\b""",RegexOption.IGNORE_CASE)
  private fun text(value:Any?,limit:Int):String{
    val raw=value as? String?:return ""
    val doc=Jsoup.parseBodyFragment(raw.take(12000))
    doc.select("script,style,iframe,form,nav,aside,footer,template,[hidden]").remove()
    return PublicWeb.compact(doc.text().replace(urls,"…").replace("**",""),limit)
  }
  fun hit(name:String,row:JSONObject,publication:PublicDocument.Publication,current:String?=null):PublicHit{
    val (tag,url,time,pre)=publication
    val title=text(row.opt("name"),110)
    val files=assets(row,name,tag)
    val artifacts=files.values.distinct().joinToString(" · ")
    val systems=platforms("$tag $title $artifacts")
    val label=if(current!=null)"$name · $LATEST · $tag · $time" else "$name · $MARK · $tag · $time · prerelease=$pre"
    val notes=text(row.opt("body"),if(current!=null)1100 else 480)
    val body=listOf(label,title,artifacts,notes)
      .filter{it.isNotBlank()}.joinToString("\n")
    val data=PublicHit.Release(name.substringAfterLast('/'),time.toString().substringBefore('T'),systems,notes,pre)
    return PublicHit(label,url.toString(),body=body,currentVersion=current,release=data)
  }
  private data class Entry(val hit:PublicHit,val date:Instant,val group:String)
  private fun entry(name:String,row:JSONObject):Entry?{
    val publication=PublicDocument.publication(name,row)?:return null
    val version=versionOf(publication.tag,name.substringAfterLast('/'),publication.prerelease)?:return null
    val hit=hit(name,row,publication)
    val suffix=channel.find(version)?.groupValues?.get(1).orEmpty().lowercase()
    val group="${publication.prerelease}/$suffix"
    return Entry(hit,publication.time,group)
  }

  /** Keep one recent publication per evidenced platform/channel before a
   * second build of the same channel. List order is not publication order. */
  fun parse(name:String,raw:String):List<PublicHit>{
    if(!PublicLookup.valid("GitHub Release",name) || raw.length !in 2..512000 ||
       '\u0000' in raw || '\uFFFD' in raw)return emptyList()
    // Release assets alone can exceed the model envelope budget. Use the
    // existing public response limit and accept one complete array only.
    val rows=runCatching{
      val parser=JSONTokener(raw)
      (parser.nextValue() as? JSONArray)?.takeIf{parser.nextClean()=='\u0000'}
    }.getOrNull()?:return emptyList()
    if(rows.length()>100)return emptyList()
    val ordered=(0 until rows.length()).mapNotNull{i->rows.optJSONObject(i)?.let{entry(name,it)}}
      .sortedByDescending{it.date}.distinctBy{it.hit.url}
    val seen=mutableMapOf<String,MutableSet<String>>()
    val representatives=ordered.filter{entry->
      val platforms=entry.hit.release!!.platforms
      val newChannel=entry.group !in seen
      val newPlatform=seen.getOrPut(entry.group){mutableSetOf()}.addAll(platforms)
      newChannel || newPlatform
    }
    return (representatives+ordered).distinctBy{it.hit.url}.take(4).map{it.hit}
  }
}
