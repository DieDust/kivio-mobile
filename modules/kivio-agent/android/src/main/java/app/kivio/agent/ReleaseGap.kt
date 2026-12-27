package app.kivio.agent

/** One unresolved key in a publisher lookup with several explicit keys.
 * Narrow only the public query the model already chose. The result can
 * suggest a read but never contributes a fact or a citation by itself. */
@ConsistentCopyVisibility
internal data class ReleaseGap private constructor(private val key:String,val terms:String?){
  fun candidate(links:List<PublicHit>)=leads(links).singleOrNull()

  // Two equally plausible documents for the *same* missing field can
  // share one normal read. They cannot vote for a value. Ambiguity
  // beyond that batch, or between weak hints, stays with review.
  fun leads(links:List<PublicHit>):List<PublicHit>{
    val ranked=links.distinctBy{it.url}.mapNotNull{hit->
      val title=ReleaseEvidence.versions(hit.evidenceTitle)
      if(title.isNotEmpty() && key !in title)return@mapNotNull null
      val route=pathKeys(hit)
      if(route.isNotEmpty() && key !in route)return@mapNotNull null
      val inPath=route==setOf(key)
      val snippet=hit.evidenceSnippet
      val preview=ReleaseEvidence.versions(snippet)
      // An index can name several releases precisely because it is a
      // useful alternative to another undated page about a single key.
      // A date next to the wrong row is still only a hint to read.
      val dated=ReleaseDates.contains(snippet)
      val weight=when{
        inPath || title==setOf(key)->if(dated)4 else 2
        dated && (key in title || key in preview && preview.size>1)->3
        preview==setOf(key)->if(dated)1 else 0
        else->return@mapNotNull null
      }
      hit to weight
    }
    val best=ranked.maxOfOrNull{it.second}?:return emptyList()
    val top=ranked.filter{it.second==best}
    return if(top.size==1 || top.size==2 && best>=2)top.map{it.first} else emptyList()
  }

  companion object {
    private fun pathKeys(hit:PublicHit)=PublicDocument.url(hit.url)?.encodedPath
      ?.let{ReleaseEvidence.versions(it.replace('/',' '))}.orEmpty()
    // A unique, exact key in a publisher's returned path can identify a
    // document to read when every page carries the same generic heading.
    // A conflicting heading, or two equally plausible paths, needs review.
    fun pathMatch(links:List<PublicHit>,key:String)=links.singleOrNull{
      ReleaseEvidence.versions(it.evidenceTitle).isEmpty() && pathKeys(it)==setOf(key)
    }

    // A version may already be quoted or have the v prefix. Treat only
    // entire tokens as removable keys. Do not split phrases or operators.
    fun literal(token:String):String?{
      val s=token.removeSurrounding("\"")
      val (range,key)=ReleaseEvidence.mentions(s).singleOrNull()?:return null
      return key.takeIf{range.first==0 && range.last==s.lastIndex &&
        (s.equals(key,true) || s.equals("v$key",true))}
    }

    // Keep every other qualifier in its original order. Quoting the
    // missing key also distinguishes the lookup from a failed split query.
    fun from(request:String,q:PublicLookup.Query,coverage:GoalCoverage):ReleaseGap?{
      if(!q.canSwitchIndex || q.otherIndex || !q.requireBody || q.postSite || q.nameLookup ||
          q.requiredSite.isBlank() || !q.siteAllowed() || q.discoveryOnly)return null
      val words=q.publicWords?:return null
      val publisher=PublicSearch.namedPublisher(request,q.requiredSite)?:return null
      val requested=ReleaseEvidence.versions(request)
      val approved=ReleaseEvidence.versions(words)
      if(requested.size !in 2..5 || !requested.containsAll(approved))return null
      if(!ReleaseTargets.matches(ReleaseTargets.evidenceTerm(words,q.requiredSite,request),publisher) && (approved!=requested ||
          ReleaseTargets.objectives(request,PublicPage(q.source,q.text,requiredSite=q.requiredSite))==null))return null
      if(coverage.checks.any{it.field !in setOf(GoalCoverage.Field.VERSION,GoalCoverage.Field.DATE)} ||
          coverage.missing.any{it.level!=GoalCoverage.Level.MISSING})return null
      // A continuation can carry both operands in the local checklist
      // while only authorizing a lookup for the unresolved one.
      val missing=if(approved.size==1)coverage.missing.filter{it.version in approved} else coverage.missing
      val open=missing.filter{it.field==GoalCoverage.Field.DATE}.singleOrNull()?:return null
      val key=open.version?:return null
      if(key !in requested || missing.any{it.index!=open.index})return null
      // An in-scope alternative may already exist even when the planner
      // searched for an index by name. Never invent a new outbound term.
      if(approved.isEmpty())return ReleaseGap(key,null)
      val tokens=words.split(' ').map{it to literal(it)}
      val matched=tokens.mapNotNull{it.second}
      if(key !in matched || matched.size!=matched.distinct().size || matched.toSet()!=approved ||
          tokens.any{(word,target)->target==null && '"' in word})return null
      val terms=tokens.filter{it.second==null || it.second==key}
        .joinToString(" "){(word,target)->if(target==null)word else "\""+word.removeSurrounding("\"")+"\""}
      return ReleaseGap(key,terms.takeIf{PublicWeb.indexTerm(it)})
    }
  }
}
