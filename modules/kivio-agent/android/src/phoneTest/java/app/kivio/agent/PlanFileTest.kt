package app.kivio.agent

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class PlanFileTest {
  @get:Rule val temp = TemporaryFolder()
  private val state = ByteArray(1503) { (it * 13).toByte() }
  private fun entry(examples:String="sample", engine:String="build", key:Byte=1): PlanFile =
    PlanFile(temp.root,engine,examples.toByteArray()) { digest ->
      Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(ByteArray(32){key},"HmacSHA256")) }.doFinal(digest)
    }

  @Test fun cacheRequiresMatchingEngineExamplesDeviceAndTokenBoundary() {
    val first=entry()
    assertNull(first.load(140))
    first.save(140,state)
    assertArrayEquals(state,entry().load(140))
    assertNull(entry(key=2).load(140))
    assertNull(entry(engine="other build").load(140))
    assertNull(entry(examples="other").load(140))
    assertNull(first.load(141))
    val src=temp.root.listFiles()!!.single()
    assertFalse(src.name.contains("sample"))
    src.copyTo(File(temp.root,src.name.replace("-140.kv","-141.kv")))
    assertNull(first.load(141))
  }

  @Test fun rejectsInvalidFilesBeforeDecodeAndResumesAfterNewSave() {
    val first=entry()
    first.save(640,state)
    val path=temp.root.listFiles()!!.single()
    path.appendBytes(byteArrayOf(1))
    assertNull(first.load(640))
    path.writeBytes(byteArrayOf(1,2,3))
    assertNull(first.load(640))
    first.save(640,state)
    val changed=path.readBytes()
    changed[33]=(changed[33].toInt() xor 1).toByte()
    path.writeBytes(changed)
    assertNull(first.load(640))
    first.save(640,state)
    assertArrayEquals(state,entry().load(640))
  }

  @Test fun sameEngineAcrossUiUpdatesCanReuseOnlyTheSamePlatform() {
    val lib = temp.newFile("libkivio_local.so").apply { writeBytes(state) }
    val appUpdate = temp.newFile("renamed-lib.so").apply { writeBytes(state) }
    fun id(file: File, abi:String="arm64-v8a", sdk:Int=36) = PlanFile.runtime(file,abi,sdk)
    val original = id(lib)
    entry(engine=original).save(771,state)
    assertEquals(original,id(appUpdate))
    assertArrayEquals(state,entry(engine=id(appUpdate)).load(771))
    assertNull(entry(engine=id(appUpdate,"x86_64")).load(771))
    assertNull(entry(engine=id(appUpdate,sdk=35)).load(771))
    val altered = state.clone()
    altered[0] = (altered[0].toInt() xor 127).toByte()
    appUpdate.writeBytes(altered)
    appUpdate.setLastModified(lib.lastModified())
    assertNull(entry(engine=id(appUpdate)).load(771))
    assertThrows(IllegalArgumentException::class.java) { id(temp.newFile("empty.so")) }
  }

  @Test fun invalidSizesAndUnavailableKeystoreAreNonfatal() {
    val cache=entry()
    cache.save(0,state)
    cache.save(897,state)
    cache.save(110,ByteArray(0))
    cache.save(110,ByteArray(11*1024*1024+1))
    val locked=PlanFile(temp.root,"build","sample".toByteArray()){error("locked")}
    locked.save(80,state)
    assertEquals(0,temp.root.listFiles()!!.size)
    cache.save(80,state)
    assertNull(locked.load(80))
    assertArrayEquals(state,cache.load(80))
  }

  @Test fun entryAndByteBudgetsReclaimOldPublicExamples() {
    val block=ByteArray(7*1024*1024)
    for (count in 200..208) entry().save(count,block)
    val files=temp.root.listFiles()!!
    assertEquals(3,files.size)
    assertTrue(files.sumOf{it.length()}<=24L*1024*1024)
    assertTrue(files.all{it.extension=="kv"})
    assertArrayEquals(block,entry().load(208))
    repeat(8){entry().save(it+1,state)}
    assertEquals(4,temp.root.listFiles()!!.size)
  }
}
