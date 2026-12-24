import test from 'node:test'
import assert from 'node:assert/strict'
import { portraitId, portraitLimit, portraitSize, portraitType } from './botArt'
import { equalBot, editedBot } from './libraryBots'

const art='01234567-89ab-cdef-abcd-0123456789ab.gif'
test('an avatar is one opaque local filename, never a URL or a directory',()=>{
  assert.ok(portraitId.test(art))
  for(const bad of ['../'+art, 'file://'+art, art+'?token', art+'.html', 'a.gif', 'https://foo/'+art,art+'\n'])
    assert.equal(portraitId.test(bad),false)
})

test('bounded photo and motion layouts reject oversized dimensions and forged file types',()=>{
  const header=new Uint8Array(24)
  header.set([71,73,70,56,57,97,240,0,240,0])
  assert.equal(portraitType(header),'gif')
  header[7]=4
  assert.equal(portraitType(header),undefined)
  assert.equal(portraitType(new TextEncoder().encode('<svg xmlns="http://invalid">')),undefined)
  assert.equal(portraitType(new Uint8Array(portraitLimit+1)),undefined)
  assert.equal(portraitSize('gif',768,768),true)
  assert.equal(portraitSize('webp',512,769),false)
  assert.equal(portraitSize('jpg',2048,2048),true)
  assert.equal(portraitSize('png',2048,NaN),false)
})

test('local art is an edit but never forks or replaces a followed desktop role',()=>{
  const origin={device:'desk',bot:'b',version:'v',follow:true}
  const old={id:'b',name:'QA',role:'Review',memory:'',items:'',paused:false,origin}
  const changed={...old,mascot:'fox',portrait:art}
  assert.ok(!equalBot(changed,old))
  assert.ok(!equalBot(changed,{...changed,portrait:undefined}))
  assert.deepEqual(editedBot(changed,old).origin,origin)
})
