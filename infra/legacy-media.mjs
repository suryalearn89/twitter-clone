import {readFileSync as readConfig} from 'node:fs'
const bucket=readConfig('.env','utf8').match(/^STRATUS_BUCKET=(.+)$/m)?.[1].trim()
import {account,sql} from './checks.mjs'
import assert from 'node:assert/strict'
async function run(){
 const viewer=await account()
 for(const provider of ['local','stratus']){
  const rows=sql("SELECT id FROM uploads WHERE provider='"+provider+"' AND layout_version=1 AND status='ready' AND post_id IS NOT NULL ORDER BY created DESC LIMIT 2").split('\n')
  assert.equal(rows.length,2)
  for(const id of rows){
   if(provider==='local'){
    const postId=sql("SELECT post_id FROM uploads WHERE id='"+id+"'")
    const post=await viewer.api('/tweets/'+postId)
    assert.ok(post.body.length>0&&post.mediaIds.length===0)
    await assert.rejects(viewer.api('/media/'+id),/404/)
    continue
   }
   const item=await viewer.api('/media/'+id)
   for(const [area,url] of [['ready',item.readUrl],['thumb',item.thumbnailUrl]]){
    const parsed=new URL(url)
    assert.ok(parsed.hostname===(provider==='local'?'127.0.0.1':bucket+'-development.zohostratus.in'))
    const path=decodeURIComponent(parsed.pathname)
    assert.ok(!path.includes('/users/')&&path.endsWith('/'+area+'/'+id))
    const response=await fetch(url,{headers:{Range:'bytes=0-15'}})
    assert.ok(response.ok)
    await response.body.cancel()
   }
  }
  console.log(provider==='local'?'PASS old posts intact without local media, direct lookup 404':'PASS legacy hosted reads and thumbnails')
 }
}
run().catch(e=>{console.error('Legacy check failed',e.name);process.exitCode=1})
