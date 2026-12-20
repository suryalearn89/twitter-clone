import {account,until,sql} from './checks.mjs'
import {execFileSync} from 'node:child_process'
import {writeFileSync,readFileSync} from 'node:fs'
import assert from 'node:assert/strict'
const file='target/legacy-ids.json'
async function main(){
 const a=await account()
 const ids=[]
 for(const video of [false,true]){
  const fixture='target/fixture.'+(video?'mp4':'png')
  if(process.argv.includes('--prepare')){
   const bytes=execFileSync('podman',['exec','twitter-local-app-1','ffmpeg','-loglevel','error','-f','lavfi','-i','color=teal:s=64x64:d=1','-threads','1',...video?['-c:v','libx264','-movflags','frag_keyframe+empty_moov','-f','mp4']:['-frames:v','1','-c:v','png','-f','image2pipe'],'pipe:1'])
   writeFileSync(fixture,bytes)
   const grant=await a.api('/media','POST',{mime:video?'video/mp4':'image/png',size:bytes.length})
   assert.ok(new URL(grant.uploadUrl).hostname==='127.0.0.1')
   assert.ok((await fetch(grant.uploadUrl,{method:'PUT',headers:grant.headers,body:bytes})).ok)
   await a.api('/media/'+grant.id+'/complete','POST')
   await until(async()=> (await a.api('/media/'+grant.id)).status==='ready','legacy readiness')
   await a.api('/tweets','POST',{kind:'post',body:'Local media compatibility test',mediaIds:[grant.id]})
   ids.push(grant.id)
  }else{
   const id=JSON.parse(readFileSync(file))[Number(video)]
   const grant=await a.api('/media/'+id)
   assert.ok(new URL(grant.readUrl).hostname==='127.0.0.1')
   assert.ok((await fetch(grant.readUrl)).ok)
   assert.equal(sql("SELECT provider FROM uploads WHERE id='"+id+"'"),'local')
  }
 }
 if(ids.length)writeFileSync(file,JSON.stringify(ids))
 console.log('PASS local image and video compatibility')
}
main().catch(e=>{console.error('Check failed',e.name);process.exitCode=1})
