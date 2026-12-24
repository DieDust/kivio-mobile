package app.kivio.agent

/** Decode only the planner's typed values. An empty value requires synthesis. */
internal object DeviceReadings {
  val all = listOf("battery", "charging", "storage", "memory", "time")

  fun fields(value:String):List<String>? {
    if(value=="all")return all
    val parts=value.split(',').map(String::trim)
    return parts.takeIf { it.size<=all.size && it.all(all::contains) }?.distinct()
  }

  // Coalesce independent reads without losing any requested output or skipping
  // another tool. Unknown fields cannot silently expand the requested scope.
  fun direct(steps:List<GoalStep>):List<String>? {
    val keys=linkedSetOf<String>()
    for(step in steps){
      if(step.tool!="status")return null
      keys.addAll(fields(step.value)?:return null)
    }
    return keys.toList().ifEmpty { null }
  }
}
