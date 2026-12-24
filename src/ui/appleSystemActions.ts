import type { ApplePrefs } from './applePreferences'
import type { AppleTurn } from './appleTurn'
import { literalMessage, type SystemAction, type SystemActions } from './appleTask'

type Key = {thread:string; scope:string; turn:number; index:number; token:string}
function change(state:ApplePrefs,key:Key,apply:(turn:AppleTurn,action:SystemAction)=>AppleTurn):ApplePrefs {
  const threads = state.threads.filter(t=>t.id===key.thread)
  if(threads.length!==1)return state
  const matches=threads[0].turns.filter(v=>v.id===key.turn && v.scope===key.scope)
  if(matches.length!==1)return state
  const turn=matches[0]
  const item=turn.reply.actions[key.index]
  if(!item || (item.kind!=='reminder' && item.kind!=='sms') ||
     turn.applied.includes(item) || turn.imported || turn.attachment)return state
  const next=apply(turn,item)
  if(next===turn)return state
  return {...state,threads:state.threads.map(t=>t!==threads[0]?t:
    {...t,turns:t.turns.map(v=>v===turn?next:v)})}
}

// Each visible card reserves its own slot durably before a native call. OS
// prompts can outlive the current route, or even the process that made them.
export function reserveSystemAction(state:ApplePrefs,key:Key,offer:SystemAction,local:SystemActions,now:number){
  return change(state,key,(turn,action)=>{
    if(action!==offer || !key.token || turn.localRuns?.[key.index])return turn
    if(action.kind==='reminder'){
      if(!local.reminders || !(action.due*1000>now))return turn
    } else if(!local.messages || turn.reply.actions.length!==1 ||
      !literalMessage(action.phone,action.text,turn.question))return turn
    return {...turn,localRuns:{...turn.localRuns,[key.index]:{id:key.token,state:'running'}}}
  })
}

export function settleSystemAction(state:ApplePrefs,key:Key,outcome:string){
  return change(state,key,(turn,action)=>{
    const run=turn.localRuns?.[key.index]
    if(!run || run.id!==key.token || run.state!=='running')return turn
    const runs={...turn.localRuns}
    delete runs[key.index]
    const success=action.kind==='reminder'?'saved':'submitted'
    if(outcome===success)return {...turn,applied:[...turn.applied,action],localRuns:runs}
    const refused=['cancelled','invalid','denied','unavailable','failed'].includes(outcome)
    if(!refused)runs[key.index]={...run,state:'unknown'}
    return {...turn,localRuns:runs}
  })
}
