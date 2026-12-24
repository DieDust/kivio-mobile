package app.kivio.agent

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.media.*
import android.media.audiofx.AcousticEchoCanceler
import android.os.*
import android.speech.RecognitionListener
import android.speech.SpeechRecognizer
import kotlin.concurrent.thread
import kotlin.math.sqrt

/** Recognition and playback run only while the initiating UI owns the session. */
internal class StreamingVoice(private val context:Context,private val quietMs:Long=WakeTiming.quiet) {
  private val main=Handler(Looper.getMainLooper())
  @Volatile private var cancelled=false
  @Volatile private var finishRequested=false
  @Volatile private var pipe:SpeechPipe?=null
  @Volatile private var playback:AudioTrack?=null
  @Volatile private var worker:Thread?=null
  private fun callback(block:()->Unit){main.post{if(!cancelled)block()}}
  fun cancel(){
    cancelled=true
    main.removeCallbacksAndMessages(null)
    // Barge-in must discard audio already buffered by the platform as well as the network.
    playback?.let{runCatching{it.pause();it.flush()}}
    worker?.interrupt()
    pipe?.close()
  }
  fun finish(){finishRequested=true}
  private fun start(out:Boolean, failure:()->Unit, work:(VoiceSpec,SpeechPipe)->Unit) {
    worker=thread(name=if(out)"kivio-read" else "kivio-dictate"){
      try{
        val p=VoiceOptions.active(context,out)
        SpeechPipe(p,quietMs=quietMs).use {session->
          pipe=session
          if(!cancelled)work(p,session)
        }
      }catch(_:Exception){callback(failure)}
      finally{pipe=null}
    }
  }

  @SuppressLint("MissingPermission")
  fun listen(ready:()->Unit,rms:(Float)->Unit,preview:(String)->Unit,stop:()->Unit,
             result:(String)->Unit,failure:()->Unit,echoControl:((Boolean)->Unit)?=null) = start(false,failure){p,session->
    fun safe()=!cancelled && !context.getSystemService(KeyguardManager::class.java).isKeyguardLocked &&
      context.getSystemService(PowerManager::class.java).isInteractive &&
      context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)==0
    check(safe())
    if(finishRequested){callback{result("")};return@start}
    check(safe())
    val rate=p.rate
    val mono=AudioFormat.CHANNEL_IN_MONO
    val encoding=AudioFormat.ENCODING_PCM_16BIT
    val frame=ByteArray(rate/5) // 100 ms of mono PCM16
    val min=AudioRecord.getMinBufferSize(rate,mono,encoding)
    check(min>0)
    // Start the secure session in parallel with Android's audio setup. The
    // panel must already be visible and the microphone authorized.
    SpeechStart(rate,if(p.transcribeClip)null else session::begin,::safe,session::append).use { startup ->
      val requested=echoControl!=null && !p.transcribeClip &&
        runCatching{AcousticEchoCanceler.isAvailable()}.getOrDefault(false)
      fun record(source:Int)=AudioRecord(source,rate,mono,encoding,maxOf(min*2,frame.size*6))
      val communication=if(requested)runCatching{record(MediaRecorder.AudioSource.VOICE_COMMUNICATION)}.getOrNull() else null
      val mic=if(communication?.state==AudioRecord.STATE_INITIALIZED)communication else {
        communication?.release()
        record(MediaRecorder.AudioSource.VOICE_RECOGNITION)
      }
      var echo:AcousticEchoCanceler?=null
      val transcript=Transcript()
      var shown=""
      fun preview(){
        val next=transcript.preview
        if(next!=shown){shown=next;callback{preview(next)}}
      }
      var count=0
      var voiced=0
      try{
        check(mic.state==AudioRecord.STATE_INITIALIZED && safe())
        if(finishRequested){callback{result("")};return@start}
        if(requested && communication===mic)runCatching{
          echo=AcousticEchoCanceler.create(mic.audioSessionId)
          echo?.enabled=true
        }
        mic.startRecording()
        check(mic.recordingState==AudioRecord.RECORDSTATE_RECORDING)
        val safeOverlap=runCatching{echo?.enabled==true}.getOrDefault(false)
        callback{echoControl?.invoke(safeOverlap);ready()}
        var quiet=0
        val until=SystemClock.elapsedRealtime()+30000
        while(!finishRequested && !transcript.done && SystemClock.elapsedRealtime()<until){
          check(safe())
          val n=mic.read(frame,0,frame.size)
          check(n>0 && safe())
          var energy=0.0
          for(i in 0 until n-1 step 2){
            val x=(frame[i].toInt() and 255) or (frame[i+1].toInt() shl 8)
            energy+=x.toDouble()*x
          }
          val volume=sqrt(energy/(n/2)).toFloat()
          callback{rms((volume/350f).coerceIn(0f,9f))}
          val connected=startup.offer(if(n==frame.size)frame else frame.copyOf(n))
          count+=n
          if(connected){
            session.drain(transcript)
            preview()
          }
          if(volume>450){voiced++;quiet=0}else quiet++
          if(p.manualEndpoint && voiced>1 && quiet*100L>=quietMs)break
        }
      }finally{
        runCatching{mic.stop()}
        runCatching{echo?.release()}
        mic.release()
        frame.fill(0)
        callback(stop)
      }
      if(count==0 || (p.transcribeClip && voiced==0)){callback{result("")};return@start}
      // Releasing the microphone immediately must not truncate a short utterance
      // that ended before the first server acknowledgement.
      startup.flush()
      if(!transcript.done){
        check(safe())
        session.finishInput()
        val until=SystemClock.elapsedRealtime()+8000
        while(!transcript.done && SystemClock.elapsedRealtime()<until){
          check(safe())
          session.drain(transcript,true)
          preview()
        }
      }
      check(transcript.done && safe())
      callback{result(transcript.preview.trim())}
    }
  }

  fun speak(text:String,end:(Boolean)->Unit)=start(true,{end(false)}){p,session->
    val rate=p.rate
    val attributes=AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
      .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    val audio=context.getSystemService(AudioManager::class.java)
    val focus=AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
      .setAudioAttributes(attributes).setOnAudioFocusChangeListener{
        if(it<0 && !cancelled){cancel();end(true)}
      }.build()
    check(audio.requestAudioFocus(focus)==AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
    var track:AudioTrack?=null
    try{
      val fmt=AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate)
        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
      val output=AudioTrack.Builder().setAudioAttributes(attributes).setAudioFormat(fmt)
        .setTransferMode(AudioTrack.MODE_STREAM)
        .setBufferSizeInBytes(maxOf(rate/2,AudioTrack.getMinBufferSize(rate,fmt.channelMask,fmt.encoding))).build()
      track=output
      playback=output
      var total=0
      var tail:Byte?=null
      session.synthesize(text.take(3900)){part->
        check(!cancelled)
        val data=tail?.let{byteArrayOf(it)+part}?:part
        val size=data.size and -2
        tail=if(size<data.size)data.last() else null
        check(total+size<=rate*2*300)
        if(total==0 && size>0)output.play()
        var offset=0
        while(offset<size){
          check(!cancelled)
          val n=output.write(data,offset,minOf(4096,size-offset),AudioTrack.WRITE_BLOCKING)
          check(n>0)
          offset+=n
        }
        total+=size
      }
      check(total>0 && tail==null)
      val until=SystemClock.elapsedRealtime()+2500
      while(!cancelled && output.playbackHeadPosition<total/2 && SystemClock.elapsedRealtime()<until)Thread.sleep(20)
      callback{end(true)}
    }finally{
      playback=null
      runCatching{track?.pause();track?.flush()}
      track?.release()
      audio.abandonAudioFocusRequest(focus)
    }
  }
}

/** Both routes deliver the same lifecycle and partial results to the wake panel. */
internal class WakeRecognizer(private val c:Context,route:VoicePolicy.Engine,
  private val echoControl:((Boolean)->Unit)?=null){
  private val cloud=if(route==VoicePolicy.Engine.STREAM)StreamingVoice(c,WakeTiming.endpoint(echoControl!=null)) else null
  private val system=when{
    cloud!=null->null
    route==VoicePolicy.Engine.LOCAL && Build.VERSION.SDK_INT>=31->SpeechRecognizer.createOnDeviceSpeechRecognizer(c)
    else->SpeechRecognizer.createSpeechRecognizer(c)
  }
  private lateinit var events:RecognitionListener
  fun setRecognitionListener(delegate:RecognitionListener){
    events=delegate
    system?.setRecognitionListener(delegate)
  }
  private fun words(text:String)=Bundle().apply{putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION,arrayListOf(text))}
  fun startListening(intent:Intent){
    system?.startListening(intent)
    cloud?.listen({events.onReadyForSpeech(null)},{events.onRmsChanged(it)},{events.onPartialResults(words(it))},
      {events.onEndOfSpeech()},{events.onResults(words(it))},{events.onError(SpeechRecognizer.ERROR_NETWORK)},echoControl)
  }
  fun finish(){cloud?.finish();system?.stopListening()}
  fun cancel(){cloud?.cancel();system?.cancel()}
  fun destroy(){cloud?.cancel();system?.destroy()}
}
