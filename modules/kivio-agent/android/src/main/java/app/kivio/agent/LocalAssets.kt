package app.kivio.agent

import android.content.Context
import android.net.Uri
import android.system.Os
import java.io.*
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import javax.net.ssl.HttpsURLConnection

/** Optional data only, never executable APK code. Reuse previously provisioned files.
 * Neither archive names nor user supplied paths choose an output filename. */
internal object LocalAssets {
  const val MODEL="74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db"
  const val MODEL_BYTES=491400032L
  private const val DISK="72ed0737bf6b7631782564585f1f7ba11b5d3c931bb7d278dc03b18db301158b"
  private const val DISK_BYTES=119606256L
  private const val URL_MODEL="https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/9217f5db79a29953eb74d5343926648285ec7e67/qwen2.5-0.5b-instruct-q4_k_m.gguf"
  private val names=mapOf(MODEL to "kivio-qwen.gguf",DISK to "kivio-linux/alpine")
  private fun path(c:Context,key:String)=File(c.noBackupFilesDir,if(key==MODEL)"$MODEL.gguf" else "$DISK.img")
  private fun bytes(key:String)=if(key==MODEL)MODEL_BYTES else DISK_BYTES
  private fun present(c:Context,key:String)=path(c,key).length()==bytes(key) ||
    runCatching {c.assets.open(names.getValue(key)).use{true}}.getOrDefault(false)
  fun model(c:Context)=present(c,MODEL)
  fun linux(c:Context)=present(c,DISK)
  fun disk(c:Context):InputStream = if(path(c,DISK).length()==DISK_BYTES) path(c,DISK).inputStream()
    else c.assets.open("kivio-linux/alpine",android.content.res.AssetManager.ACCESS_STREAMING)
  @Volatile var progress:String=""
    private set
  private fun save(c:Context,key:String,input:InputStream){
    val dst=path(c,key)
    val size=bytes(key)
    require(dst.parentFile!!.usableSpace>size+24*1024*1024)
    val tmp=File.createTempFile("resource-", ".part",dst.parentFile)
    try {
      val digest=MessageDigest.getInstance("SHA-256")
      var count=0L
      val buffer=ByteArray(256*1024)
      FileOutputStream(tmp).use{out->
        while(true){
          val n=input.read(buffer)
          if(n<0)break
          count+=n
          require(count<=size)
          digest.update(buffer,0,n)
          out.write(buffer,0,n)
          progress=(if(key==MODEL)"本机模型 " else "Linux ")+(count*100/size)+"%"
        }
        out.fd.sync()
      }
      require(count==size && digest.digest().joinToString(""){"%02x".format(it)}==key)
      Os.rename(tmp.path,dst.path)
    }finally{tmp.delete()}
  }
  @Synchronized fun install(c:Context,uri:Uri?){
    progress="正在准备资源…"
    try{
      if(uri==null){
        if(model(c))return
        val connection=URL(URL_MODEL).openConnection() as HttpsURLConnection
        connection.connectTimeout=20000
        connection.readTimeout=45000
        try{
          require(connection.responseCode==200 && connection.url.protocol=="https")
          connection.inputStream.use{save(c,MODEL,it)}
        }finally{connection.disconnect()}
      }else{
        require(uri.scheme=="content")
        c.contentResolver.openInputStream(uri)!!.buffered().use{stream->
          stream.mark(8)
          val magic=ByteArray(4)
          DataInputStream(stream).readFully(magic)
          stream.reset()
          if(magic.decodeToString()=="GGUF"){save(c,MODEL,stream);return}
          // Accept the standalone Linux ZIP or the original full APK via SAF.
          var found=false
          val visited=mutableSetOf<String>()
          var expanded=0L
          var entries=0
          ZipInputStream(stream).use{zip->
            val scratch=ByteArray(131072)
            while(true){
              val e=zip.nextEntry?:break
              require(++entries<12000)
              val key=names.entries.firstOrNull{"assets/"+it.value==e.name}?.key
              if(key!=null){
                require(visited.add(key) && (e.size<0 || e.size==bytes(key)))
                require(expanded+bytes(key)<1024L*1024*1024)
                save(c,key,zip)
                expanded+=bytes(key)
                found=true
              }else{
                while(true){
                  val n=zip.read(scratch)
                  if(n<0)break
                  expanded+=n
                  require(expanded<1024L*1024*1024)
                }
              }
              if(model(c)&&linux(c)&&found)break
            }
          }
          require(found)
        }
      }
    }finally{progress=""}
  }
}
