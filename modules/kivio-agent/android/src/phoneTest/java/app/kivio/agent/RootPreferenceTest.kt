package app.kivio.agent

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test

class RootPreferenceTest {
  private val stored=mutableMapOf<String,Any>()
  private val editor=Proxy.newProxyInstance(javaClass.classLoader,
      arrayOf(SharedPreferences.Editor::class.java)){ receiver,method,args ->
    when(method.name){
      "putBoolean","putLong" -> { stored[args[0] as String]=args[1]; receiver }
      "remove" -> { stored.remove(args[0] as String); receiver }
      "apply" -> null
      else -> error(method.name)
    }
  } as SharedPreferences.Editor
  private fun setup(shell:String="authorized",system:Boolean=false)=
    TaskSetup(true,stored["root-approved-before"]==true,true,shell,true,true,systemDisplay=system)

  @Test fun aFailedExplicitCheckOnlyChangesTheNextSelection(){
    for(result in listOf("missing","unverified")){
      RootCheck.recordCheck(editor,"verified",10)
      val running=setup()
      assertEquals("root",running.availableMode)
      RootCheck.recordCheck(editor,result,20)
      assertEquals("root",running.availableMode)
      assertEquals("lsposed",setup(system=true).availableMode)
      assertEquals("shizuku",setup().availableMode)
      assertEquals(SetupStep.ROOT,setup(shell="absent").step)
      assertEquals("",setup(shell="absent").availableMode)
      assertEquals(10L,stored["root-checked-at"])
      assertNull(DisplayAuthority.beforeLease("root",false,false,true))
      RootCheck.recordCheck(editor,"verified",30)
      assertEquals("root",setup(system=true).availableMode)
      assertEquals(30L,stored["root-checked-at"])
    }
  }

  @Test fun timeoutNeitherApprovesNorErasesTheLastVerification(){
    RootCheck.recordCheck(editor,"timeout",5)
    assertTrue(stored.isEmpty())
    RootCheck.recordCheck(editor,"verified",10)
    RootCheck.recordCheck(editor,"timeout",20)
    assertEquals("root",setup().availableMode)
    assertEquals(10L,stored["root-checked-at"])
  }
}
