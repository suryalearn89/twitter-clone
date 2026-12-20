import assert from 'node:assert/strict'
import {account,pod,sql,sleep,until,restart} from './checks.mjs'
const author=await account(),reader=await account(),other=await account(),third=await account()
const follow='/me/following/'+author.id
const ids=[]
for(let i=0;i<12;i++)ids.unshift((await author.post('Seed '+i)).id)
await reader.api(follow,'PUT')
await until(async()=> (await reader.home()).length===10,'ten seeds')
assert.deepEqual(await reader.home(),ids.slice(0,10))
const page=await reader.api('/home?limit=4')
assert.deepEqual((await reader.api('/home?cursor='+page.nextCursor)).items.map(x=>x.id),ids.slice(4,10))
console.log('PASS ten-post seed and signed cursor ordering')
let post
if(process.argv.includes('--outage')){
 pod('stop','twitter-local-kafka-1')
 try{
  post=await author.post('Broker outage')
  await sleep(2400)
  assert.ok(!(await reader.home()).includes(post.id))
 }finally{pod('start','twitter-local-kafka-1')}
 await restart()
}else post=await author.post('Fanout')
await until(async()=> (await reader.home())[0]===post.id,'Kafka fanout',90)
assert.equal(sql("SELECT COUNT(*) FROM deliveries WHERE post_id='"+post.id+"' AND viewer='"+reader.id+"'"),'1')
console.log('PASS ordinary fanout'+(process.argv.includes('--outage')?' after Kafka outage and app restart':''))
await reader.api(follow,'DELETE')
assert.deepEqual(await reader.home(),[])
await reader.api(follow,'PUT')
await until(async()=> (await reader.home()).length===10,'refollow')
await until(()=>sql("SELECT COUNT(*) FROM deliveries WHERE viewer='"+reader.id+"' AND generation=1")==='0','generation cleanup')
const entity=reader.id+'/'+author.id
sql("UPDATE work_items SET done=false WHERE eid IN (SELECT eid FROM change_log WHERE entity='"+entity+"' AND revision=1)")
await sleep(1000)
assert.equal((await reader.home()).length,10)
console.log('PASS immediate unfollow, scoped cleanup, stale replay and refollow')
await other.api(follow,'PUT')
await third.api(follow,'PUT')
await until(()=>sql("SELECT COUNT(*) FROM celebrities WHERE author='"+author.id+"'")==='1','promotion')
const star=await author.post('On read')
assert.equal((await reader.home())[0],star.id)
await sleep(2500)
assert.equal(sql("SELECT COUNT(*) FROM deliveries WHERE post_id='"+star.id+"'"),'0')
console.log('PASS celebrity read merge without fanout')
const original=await other.post('Root')
const children=[]
for(let i=0;i<18;i++)children.push(await author.post('Child '+i,i%2?'quote':'reply',original.id))
const nested=await reader.post('Nested','reply',children[0].id)
await other.api('/tweets/'+original.id,'DELETE')
assert.ok(!(await reader.home()).includes(nested.id))
assert.ok(!(await reader.home()).some(id=>children.some(p=>p.id===id)))
const all=[nested,...children].map(x=>"'"+x.id+"'").join(',')
await until(()=>sql("SELECT COUNT(*) FROM change_log c JOIN work_items w ON c.eid=w.eid WHERE c.entity IN ("+all+") AND JSON_UNQUOTE(JSON_EXTRACT(c.envelope,'$.eventType'))='Deleted' AND w.done=1")==='19','recursive deletion',90)
assert.equal(sql('SELECT COUNT(*) FROM deliveries WHERE post_id IN ('+all+')'),'0')
console.log('PASS immediate ancestor filtering and 19 descendant deletions across batches')
