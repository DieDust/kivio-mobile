package app.kivio.agent

import android.content.Context

/** System changes also apply to an assistant or scheduled task started before
 * the React UI. Keep the saved choice separate from the last rendered locale. */
internal object UiLanguage {
  fun english(choice:String?,systemLanguage:String?,legacy:Boolean?=null):Boolean=when(choice){
    "en"->true
    "zh"->false
    "system"->!systemLanguage.equals("zh",true)
    else->legacy ?: !systemLanguage.equals("zh",true)
  }
}

internal fun Context.englishUi():Boolean {
  val style=getSharedPreferences("workspace-style",Context.MODE_PRIVATE)
  val choice=style.getString("language",null)
  val legacy=if(choice==null && style.contains("english"))style.getBoolean("english",false) else null
  return UiLanguage.english(choice,resources.configuration.locales[0]?.language,legacy)
}
