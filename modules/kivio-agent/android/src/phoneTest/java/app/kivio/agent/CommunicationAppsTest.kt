package app.kivio.agent

import app.kivio.agent.CommunicationApps.Evidence
import org.junit.Assert.*
import org.junit.Test

class CommunicationAppsTest {
  private val orbit=TargetApp("example.orbit","星舟")
  private val messenger=Evidence(messaging=true,text=true)
  private fun discover(app:TargetApp,evidence:Evidence,named:String="")=
    CommunicationApps.select(listOf(app),mapOf(app.packageId to evidence),named)

  @Test fun unfamiliarPackagesCanBeDiscoveredWithoutKnownAliases(){
    val apps=listOf(orbit,TargetApp("example.first","Team Chat"),TargetApp("example.second","夜航"),
      TargetApp("example.third","Ribbon"))
    val facts=apps.map{it.packageId}.zip(listOf(messenger,Evidence(social=true,text=true),
      Evidence(social=true,contacts=true),Evidence(contacts=true,text=true))).toMap()
    val channels=CommunicationApps.select(apps,facts)
    assertEquals(apps.map{it.packageId},channels.map{it.packageId})
    for(channel in channels){
      assertNull(MessageChannel.from(channel.label))
      assertEquals(channel.packageId,TaskRouter.bind(channel.label,apps,channel.label)?.packageId)
    }
    assertTrue(CommunicationApps.select(listOf(orbit),mapOf("example.other" to messenger)).isEmpty())
  }

  @Test fun aSpecificNameCanQualifyASocialAppButCannotTurnAnyAppIntoAMessenger(){
    val social=Evidence(social=true)
    assertEquals(orbit.packageId,discover(orbit,social,"星舟").single().packageId)
    for(request in listOf("","星","用星舟给小吴发消息","example.orbit","QQ"))
      assertTrue(discover(orbit,social,request).isEmpty())
    for(weak in listOf(Evidence(),Evidence(text=true),Evidence(contacts=true),
      Evidence(text=true,contacts=true,otherHandler=true),Evidence(text=true,contacts=true,smsPermission=true)))
      assertTrue(discover(orbit,weak,orbit.title).isEmpty())
  }

  @Test fun reservedPackagesRemainAvailableWithoutPublicShareDeclarations(){
    val qq=TargetApp(MessageChannel.QQ.packageId,"离线测试 · 虚构联系人")
    val wx=TargetApp(MessageChannel.WECHAT.packageId,"WeChat")
    assertEquals(MessageChannel.QQ,discover(qq,Evidence(text=true)).single())
    assertEquals(MessageChannel.WECHAT,discover(wx,Evidence()).single())
    for(app in listOf(qq,wx,orbit)){
      val dual=Evidence(messaging=app==orbit,smsPermission=true,otherHandler=true)
      assertEquals(app.packageId,discover(app,dual).single().packageId)
      assertTrue(discover(app,dual.copy(smsHandler=true),app.title).isEmpty())
    }
  }

  @Test fun duplicateAndReservedLabelsCannotBeClaimedByOtherPackages(){
    for(title in listOf("QQ","ＱＱ","Q  Q","微信","weixin","WeChat","ＷｅＣｈａｔ","We Chat","Twitter"))
      assertTrue(discover(orbit.copy(title=title),messenger,title).isEmpty())
    val app=orbit.copy(title="Team Chat")
    for(title in listOf("Team Chat","team chat","Ｔｅａｍ Chat","TeamChat")){
      val apps=listOf(app,TargetApp("example.clone",title))
      assertTrue(CommunicationApps.select(apps,mapOf(app.packageId to messenger),app.title).isEmpty())
    }
  }

  @Test fun unsafeLabelsRestrictedPackagesAndDedicatedToolsStayOut(){
    for(title in listOf("","example.app","Bad\nName","Star\u200BChat","open://chat","Star／Chat"))
      assertTrue(discover(orbit.copy(title=title),messenger).isEmpty())
    for(id in listOf("example.payment","example.wallet","com.android.chrome","com.android.documentsui","com.google.android.gm"))
      assertTrue(discover(orbit.copy(packageId=id),messenger).isEmpty())
    assertTrue(discover(orbit.copy(defaultCalculator=true),messenger).isEmpty())
  }

  @Test fun genericFileWildcardsAreNotTextSharingEvidence(){
    for(type in listOf("text/plain","text/*","text"))assertTrue(CommunicationApps.isTextType(type))
    for(type in listOf("*","*/*","image/*","application/octet-stream","text/html"))
      assertFalse(CommunicationApps.isTextType(type))
  }
}
