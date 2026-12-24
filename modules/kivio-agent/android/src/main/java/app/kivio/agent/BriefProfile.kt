package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject

/** One-shot copy requests must not consume a chat's reasoning override. */
internal fun briefProvider(source:JSONObject):JSONObject {
  val copy=JSONObject(source.toString())
  val options=Efforts.resolve(copy)
  val levels=if(ModelUse.name(copy.optString("model"))==DecisionRoute.MODEL)
    listOf("none","low","minimal","min","off") else listOf("low","minimal","min","none","off")
  val light=levels
    .firstNotNullOfOrNull { level -> options.values.find{it.equals(level,ignoreCase=true)} }
  return copy.put("effort",light).put("nested_effort",options.nested)
}

internal fun sameMemoryProvider(expected:JSONObject,actual:JSONObject?)=actual!=null &&
  listOf("id","endpoint","model","service","key").all{expected.optString(it)==actual.optString(it)}

/** Public name and binding only. The credential is read again at dispatch. */
internal fun briefInfo(profile:JSONObject):JSONObject {
  val model=profile.getString("model")
  val endpoint=profile.getString("endpoint")
  val id=profile.getString("id")
  return JSONObject().put("model",model)
    .put("scope",JSONArray(listOf(id,endpoint,model,profile.optString("service"))).toString())
    .put("provider",profile.optString("name").ifBlank{java.net.URI(endpoint).host})
    .put("effort",profile.optString("effort"))
}
