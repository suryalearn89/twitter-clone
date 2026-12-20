import {account,until,pod} from './checks.mjs'
import assert from 'node:assert/strict'
const a=await account(),tag='#t'+crypto.randomUUID().slice(0,8)
const ids=[]
for(let i=0;i<4;i++)ids.push((await a.post(tag+' '+tag.toUpperCase()+'!')).id)
const score=async()=> (await a.api('/trends')).find(x=>x.tag===tag)?.count??0
await until(async()=>await score()===4,'normalized trend')
const key=pod('exec','twitter-local-redis-1','redis-cli','--scan','--pattern','current:trends:*').split('\n')[0]
assert.ok(Number(pod('exec','twitter-local-redis-1','redis-cli','TTL',key))>0)
await a.api('/tweets/'+ids.pop(),'PATCH',{body:'edited'})
await until(async()=>await score()===3,'edit')
for(const id of ids)await a.api('/tweets/'+id,'DELETE')
await until(async()=>await score()===0,'deletion')
console.log('PASS trends normalization, TTL, edit and removal')
