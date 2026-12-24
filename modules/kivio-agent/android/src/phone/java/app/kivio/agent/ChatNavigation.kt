package app.kivio.agent

/** A return to the contact list is navigation, never evidence of identity.
 * Accept the actual toolbar affordance, not text in the conversation or a
 * coordinate that happens to be near the left edge. */
internal object ChatNavigation {
  private val labels=setOf("返回","返回上一页","返回消息","返回消息列表","返回联系人","返回聊天列表",
    "返回会话列表","返回好友列表","back","navigate up","back to chats","back to messages","go back")
  private val unread=Regex("""(?:\s*[（(]\s*\d{1,5}\+?\s*[）)]|\s*[,，·]\s*(?:未读消息\s*\d{1,5}\+?条?|\d{1,5}\+?条未读消息))$""")
  private val keys=setOf("nav_back","btn_back","back_button","button_back","iv_back","toolbar_back",
    "action_bar_up","navigation_back","back_btn","back_icon","action_back")
  fun labelled(value:String)=value.trim().lowercase().replace(unread,"").trim() in labels
  fun marker(label:String,key:String,icon:Boolean,bar:Boolean)=
    labelled(label) || label.isBlank() && icon && bar && key.lowercase() in keys

  fun inCorner(left:Int,top:Int,right:Int,bottom:Int,width:Int,height:Int):Boolean =
    left>=0 && top>=0 && right>left && bottom>top && right<=width/3 &&
      bottom<=height/4 && bottom-top<=height/6 && top+(bottom-top)/2<=height/6
}
