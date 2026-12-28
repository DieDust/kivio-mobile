import { memo, useEffect, useMemo, useRef, useState, type ReactNode } from 'react'
import { Animated, Easing, View, type GestureResponderEvent } from 'react-native'
import Svg, { Ellipse, Path } from 'react-native-svg'
import { momo } from '../generated/momo'
import { botTint, useKit } from './kit'
import { useAppActive, useScreenFocused } from './motionClock'
import { MotionPress } from './pressMotion'
import { BotPhoto } from './botPhoto'

type FaceProps = {
  size: number
  working?: boolean
  restMs?: number
  visible?: boolean
  children?: ReactNode
  mascot?: string
  portrait?: string
  color?: string
  staticFace?: boolean
  accessibleLabel?: string
  onTap?: () => void
  interactive?:boolean
}
const clamp = (n: number) => Math.min(1, Math.max(-1, n))

/** One brief pose, then no frame clock. Touch has its own channel so a
 * cancelled gesture never leaves a frozen squint or restarts a network task. */
export const LivingBot = memo(function LivingBot({
  size, working = false, restMs, visible = true, children, mascot, portrait, color,
  onTap, accessibleLabel, interactive=!!onTap, staticFace=false,
}: FaceProps) {
  const { c, dark, reduceMotion, t } = useKit()
  const focused = useScreenFocused(visible)
  const shown = useAppActive(focused)
  const animate = shown && !staticFace && !reduceMotion
  const [replay, cue] = useState(0)
  const motion = useMemo(() => ({
    pose: new Animated.Value(0), push: new Animated.Value(0),
    dx: new Animated.Value(0), dy: new Animated.Value(0),
    jump: new Animated.Value(0),
  }), [])
  const {pose,push,dx,dy,jump} = motion
  const held = useRef(false)
  useEffect(() => {
    if (!animate) {
      held.current=false
      for(const value of Object.values(motion))value.setValue(0)
      return
    }
    if(portrait)return
    let done=false
    let timer:ReturnType<typeof setTimeout>
    const cycle=()=>{
      if(done)return
      pose.setValue(0)
      Animated.timing(pose,{
        toValue:1, duration:working ? 1260 : 1930, easing:Easing.linear,
        isInteraction:false, useNativeDriver:true,
      }).start(({finished})=>{
        if(done || !finished)return
        timer=setTimeout(cycle, restMs ?? (working ? 1680 : 4550))
      })
    }
    timer=setTimeout(cycle,working ? 65 : 360)
    return ()=>{done=true;clearTimeout(timer);pose.stopAnimation();pose.setValue(0)}
  },[animate,working,restMs,motion,pose,portrait])
  const u=size/64
  const shapes=useMemo(()=>{
    const samples=(v:Animated.Value, inputRange:number[], outputRange:number[]) =>
      v.interpolate({inputRange,outputRange,extrapolate:'clamp'})
    const bob=samples(pose,[0,.14,.26,.37,.54,.67,.84,1],[0,-.4,-1.7,-2.35,-1.8,-.6,.25,0])
    const look=samples(pose,[0,.09,.17,.38,.46,.57,.67,.82,.96,1],
      working ? [0,0,-6,-6,0,0,3,3,0,0] : [0,0,-3.7,-3.7,-3,-1,1.7,1.7,0,0])
    const blink=samples(pose,[0,.11,.149,.16,.207,.62,.675,.68,.73,1],
      [1,1,.09,.09,1,1,working ? .19:1,working ? .2:1,1,1])
    const nod=samples(jump,[0,.16,.31,.42,.64,.82,1],[0,-6,-8.6,-7,.82,-1.4,0])
    const turn=samples(jump,[0,.22,.5,.68,1],[0,-9,4,1,0])
    const tilt=samples(pose,[0,.23,.34,.45,.6,.77,.91,1],[0,-3,-4,-3,0,3,1,0])
    const angle=Animated.add(Animated.add(turn,tilt),Animated.multiply(dx,6)).interpolate({
      inputRange:[-22,22],outputRange:['-22deg','22deg'],
    })
    const sy=Animated.add(Animated.multiply(push,-.105),
      samples(jump,[0,.14,.36,.53,.64,.76,1],[1,1.09,1.02,1,.92,1.035,1]))
    return {
      body:{transform:[
        {translateY:Animated.multiply(Animated.add(Animated.add(bob,nod),Animated.multiply(push,2.65)),u)},
        {rotate:angle},{scaleY:sy},{scaleX:Animated.subtract(2,sy)},
      ]},
      eyes:{ transform:[
        {translateX:Animated.multiply(Animated.add(look,Animated.multiply(dx,5.5)),u)},
        {translateY:Animated.multiply(Animated.add(Animated.multiply(dy,4.1),samples(jump,[0,.26,.62,1],[0,-2,1,0])),u)},
        {scaleY:Animated.multiply(blink,samples(jump,[0,.08,.17,.42,.51,.62,1],[1,.12,1,1,.18,1,1]))},
      ]},
      star:{opacity:samples(jump,[0,.1,.24,.49,.77,1],[0,0,.95,.91,0,0]),
        transform:[{translateY:Animated.multiply(jump,-12*u)},{rotate:jump.interpolate({inputRange:[0,1],outputRange:['-20deg','48deg']})},
          {scale:samples(jump,[0,.23,.39,.8,1],[.25,1.05,1,.3,.3])}]},
    }
  },[dx,dy,pose,jump,push,working,u])
  function spring(value:Animated.Value,toValue:number){
    Animated.spring(value,{toValue,stiffness:400,damping:26,mass:.65,useNativeDriver:true,isInteraction:false}).start()
  }
  function lookAt(e:GestureResponderEvent, immediate=false){
    if(!held.current || !animate)return
    const diameter=Math.max(44,size)
    const x=clamp(2*e.nativeEvent.locationX/diameter-1)
    const y=clamp(2*e.nativeEvent.locationY/diameter-1)
    if(!Number.isFinite(x+y))return
    if(immediate){dx.setValue(x);dy.setValue(y)}
    else {spring(dx,x);spring(dy,y)}
  }
  function press(e:GestureResponderEvent){
    if(!animate)return
    held.current=true
    lookAt(e)
    spring(push,1)
  }
  function release(){
    if(!held.current)return
    held.current=false
    spring(dx,0);spring(dy,0);spring(push,0)
  }
  function respond(){
    release()
    if(animate) {
      if(portrait)cue(i=>i+1)
      jump.setValue(0)
      Animated.timing(jump,{toValue:1,duration:660,easing:Easing.linear,isInteraction:false,useNativeDriver:true}).start()
    }
    onTap?.()
  }
  const shape=mascot && Object.hasOwn(momo,mascot) ? momo[mascot] : undefined
  const ink=shape?botTint(color || shape.defaultColor,mascot!,dark).ink:c.accent
  const body=(
    <View style={{width:size,height:size,alignItems:'center',justifyContent:'center'}}
        accessible={false} pointerEvents="none" accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
      <Animated.View style={[{alignItems:'center',justifyContent:'center'},shapes.body]}>
        {children ?? (
          <View style={{width:size,height:size}}>
            <Svg width={size} height={size} viewBox={shape ? '24 24 192 192' : '0 0 64 64'}>
              <Path fill={ink} d={shape?.bodyD ?? 'M5 34C4 18 13 8 27 6C44 3 57 14 59 30C61 46 49 57 34 58C19 59 6 49 5 34Z'} />
            </Svg>
            <Animated.View style={[{position:'absolute',top:shape? -7*u: -9*u,left:0},shapes.eyes]}>
              <Svg width={size} height={size} viewBox={shape?'24 3 192 192':'0 0 64 64'}>
                {shape ? shape.eyes.map((d,i)=><Path key={i} d={d} fill="#fffdf8"/>) : <>
                  <Ellipse cx={28} cy={33} rx={3.1} ry={5.4} fill={c.onAccent} transform="rotate(-9 28 33)" />
                  <Ellipse cx={42} cy={32} rx={3.1} ry={5.4} fill={c.onAccent} transform="rotate(-9 42 32)" />
                </>}
              </Svg>
            </Animated.View>
            {!!portrait && <BotPhoto id={portrait} size={size} shown={shown} play={animate} replay={replay}/>}
          </View>
        )}
      </Animated.View>
      {interactive && animate && (
        <Animated.View style={[{position:'absolute',top:2*u,right:0},shapes.star]}>
          <Svg width={16*u} height={16*u} viewBox="0 0 20 20">
            <Path fill={ink} d="M10 0Q11.2 8.8 20 10Q11.2 11.2 10 20Q8.8 11.2 0 10Q8.8 8.8 10 0Z"/>
          </Svg>
        </Animated.View>
      )}
    </View>
  )
  return interactive ? (
    <MotionPress accessibilityRole="button" accessibilityLabel={accessibleLabel || t("和 Bot 打招呼","Say hi to your Bot")}
      pressScale={1} onPressIn={press} onTouchMove={e=>lookAt(e,true)}
      onPressOut={release} onPress={respond}
      style={{alignItems:"center",justifyContent:"center",minWidth:44,minHeight:44}}>{body}</MotionPress>
  ) : body
})
