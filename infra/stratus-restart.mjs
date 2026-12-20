import {readFileSync as readConfig} from 'node:fs'
const bucket=readConfig('.env','utf8').match(/^STRATUS_BUCKET=(.+)$/m)?.[1].trim()
import {account,sql,restart,until} from './checks.mjs'
import assert from 'node:assert/strict'
async function run(){
 const host=bucket+'-development.zohostratus.in'
 const a=await account()
 const ids=sql("SELECT id FROM uploads WHERE provider='stratus' AND status='ready' AND post_id IS NOT NULL ORDER BY created DESC LIMIT 2").split('\n')
 assert.equal(ids.length,2)
 await restart()
 for(const id of ids){
  const state=await a.api('/media/'+id)
  assert.ok(new URL(state.readUrl).hostname===host)
  const file=await fetch(state.readUrl)
  assert.ok(file.ok&&(await file.arrayBuffer()).byteLength>0)
 }
 console.log('PASS post-restart token renewal and both hosted reads')
 const bytes=Buffer.from('invalid image fixture')
 const grant=await a.api('/media','POST',{mime:'image/png',size:bytes.length})
 assert.ok(new URL(grant.uploadUrl).hostname===host)
 assert.ok((await fetch(grant.uploadUrl,{method:'PUT',headers:grant.headers,body:bytes})).ok)
 await a.api('/media/'+grant.id+'/complete','POST')
 await until(async()=> (await a.api('/media/'+grant.id)).status==='rejected','invalid image')
 console.log('PASS forged image rejected')
}
run().catch(e=>{console.error('Hosted verification failed',e.name);process.exitCode=1})
