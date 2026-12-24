package app.kivio.agent

/** Resolve one locally visible launcher label. Neither a fetched page nor
 * a model is allowed to supply a package id for PackageManager. */
internal object InstalledRelease {
  private val number=Regex("""[vV]?\d{1,6}(?:\.\d{1,8}){1,3}(?:[-.](?:beta|alpha|rc|preview|dev|nightly|canary)(?:[-.]?\d{1,6})?)?""",RegexOption.IGNORE_CASE)
  fun clean(value:String?)=value?.takeIf{number.matches(it)}
  fun bound(product:String,prompt:String,query:PublicLookup.Query):Boolean{
    if(!product.matches(Regex("""[A-Za-z0-9][A-Za-z0-9._+-]{1,39}""")))return false
    val literal=Regex("(?<![a-z0-9_])"+Regex.escape(product)+"(?![a-z0-9_])",RegexOption.IGNORE_CASE)
    return literal.containsMatchIn(prompt) && literal.containsMatchIn(PublicationReview.subject(query)) &&
      ResearchBrief.forRequest(prompt).allowLocalComparison
  }
  fun resolve(product:String,labels:Sequence<Pair<String,String>>):String?{
    val exact=labels.filter{(_,label)->label.trim().equals(product,true)}
      .map{it.first}.distinct().take(2).toList()
    return exact.singleOrNull()
  }
}
