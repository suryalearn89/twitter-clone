import assert from 'node:assert/strict'
import {execFileSync} from 'node:child_process'
const base='http://127.0.0.1:8080/api/v1'
const uuid=()=>crypto.randomUUID()
async function call(path,method='GET',data,cookie='',version,key=uuid()){
 const r=await fetch(base+path,{method,headers:{cookie,'Content-Type':'application/json','X-CSRF':'1','Idempotency-Key':key,...(version?{'If-Match':String(version)}:{})},body:JSON.stringify(data)})
 const result={status:r.status,data:await r.json().catch(()=>null),cookie:r.headers.get('set-cookie')?.split(';')[0]}
 if(r.status>=500)console.error(path,result.status,result.data)
 return result
}
const username='u'+uuid().slice(0,8), password=uuid(),email=username+'@example.org'
const user={username,password,email,displayName:'Live check'}
const signup=(u,key)=>call('/users','POST',u,'',null,key)
const keys=Array.from({length:6},uuid)
const registrations=await Promise.all(keys.map((key,i)=>signup({...user,username:i%2?username.toUpperCase():username},key)))
assert.deepEqual(registrations.map(x=>x.status).sort(),[201,409,409,409,409,409])
const winner=registrations.findIndex(x=>x.status===201)
const id=registrations[winner].data.id
assert.equal((await signup(user,keys[winner])).data.id,id)
assert.equal((await signup({...user,username:username+'b',email:email.toUpperCase()})).status,409)
assert.equal((await signup({...user,email:'alt'+email})).status,409)
const login=()=>call('/sessions','POST',{usernameOrEmail:username,password})
const a=await login(),b=await login()
assert.equal(a.status,200)
const claims=JSON.parse(Buffer.from(a.cookie.split('.')[1],'base64url'))
assert.equal(claims.exp-claims.iat,259200)
const profile=(cookie)=>call('/users/me','GET',undefined,cookie)
assert.equal((await profile(a.cookie)).data.id,id)
const patch=data=>call('/users/me','PATCH',data,a.cookie,1)
assert.equal((await patch({username:'changed',displayName:'Hi',bio:''})).status,400)
assert.equal((await patch({displayName:'Edited',bio:'Saved'})).status,200)
assert.equal((await patch({displayName:'Stale',bio:''})).status,412)
assert.equal((await profile(b.cookie)).data.bio,'Saved')
assert.equal((await call('/sessions/current','DELETE',undefined,a.cookie)).status,204)
assert.equal((await profile(a.cookie)).status,401)
assert.equal((await profile(b.cookie)).status,200)
console.log('Registration race, normalization, replay, fixed JWT, edit conflict and session revocation passed')
function sql(query){
 return execFileSync('podman',['exec','twitter-local-registry-1','sh','-c','MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot -N registry -e "$1"','sh',query],{encoding:'utf8'}).trim()
}
assert.match(id,/^[0-9a-f-]{36}$/)
sql("UPDATE sessions SET expires=UNIX_TIMESTAMP()-1 WHERE user_id='"+id+"'")
assert.equal((await profile(b.cookie)).status,401)
const pending=uuid()
sql("INSERT INTO accounts(id,username,email,display_name,password_hash,request_id,shard) SELECT '"+pending+"',concat(username,'r'),concat('r',email),display_name,password_hash,UUID(),1-shard FROM accounts WHERE id='"+id+"'")
for(let i=0;i<15&&sql("SELECT active FROM accounts WHERE id='"+pending+"'")!=='1';i++) await new Promise(resolve=>setTimeout(resolve,1000))
const recovered=await call('/sessions','POST',{usernameOrEmail:username+'r',password})
assert.equal((await profile(recovered.cookie)).data.id,pending)
console.log('Server expiry and pending registration recovery on opposite shard passed')
if(process.argv.includes('--social')){
 const one=(await login()).cookie,two=recovered.cookie,uid=pending
 const api=(path,method='GET',body,who=one,version,key)=>call(path,method,body,who,version,key)
 const edge='/me/following/'+uid
 assert.equal((await api('/lookup/'+username+'r')).data.id,uid)
 assert.equal((await api('/me/following/'+id,'PUT')).status,400)
 const follows=await Promise.all(Array.from({length:4},()=>api(edge,'PUT')))
 assert.ok(follows.every(x=>x.status===204),JSON.stringify(follows))
 assert.deepEqual((await api('/users/'+uid+'/followers')).data.items.map(p=>p.id),[id])
 assert.equal((await api(edge,'DELETE')).status,204)
 assert.equal((await api(edge)).data.following,false)
 assert.equal((await api('/users/'+uid+'/followers')).data.items.length,0)
 assert.equal((await api(edge,'PUT')).status,204)
 assert.equal((await api('/users/'+id+'/following')).data.items[0].id,uid)
 console.log('Concurrent follow, unfollow visibility and refollow passed')
 const key=uuid()
 const publish=(kind,body,parentId,who=one,k=uuid())=>api('/tweets','POST',{kind,body,parentId},who,null,k)
 const post=await publish('post','First',null,one,key)
 assert.equal(post.status,201)
 const root=post.data.id,url='/tweets/'+root
 assert.equal((await publish('post','First',null,one,key)).data.id,root)
 assert.equal((await publish('post','Other',null,one,key)).status,409)
 assert.equal((await api(url,'PATCH',{body:'Bad'},two,1)).status,403)
 assert.equal((await api(url,'DELETE',undefined,two)).status,403)
 const edits=await Promise.all(['Edited A','Edited B'].map(body=>api(url,'PATCH',{body},one,1)))
 assert.deepEqual(edits.map(e=>e.status).sort(),[200,412])
 const reply=await publish('reply','Reply',root,two),quote=await publish('quote','Quote',root,two)
 assert.equal(reply.status,201);assert.equal(quote.status,201)
 const nested=await publish('quote','Nested',reply.data.id,two)
 assert.equal(nested.status,201)
 const replies=await api(url+'/replies')
 assert.equal(replies.status,200)
 assert.deepEqual(replies.data.items.map(p=>p.id),[reply.data.id])
 const feed='/users/'+uid+'/tweets'
 const page=(await api(feed+'?limit=1')).data
 assert.equal(page.items[0].id,nested.data.id)
 assert.equal((await api(feed+'?cursor='+page.nextCursor)).data.items.length,2)
 assert.equal((await api(feed+'?cursor='+page.nextCursor+'x')).status,400)
 assert.equal((await api(url,'DELETE')).status,204)
 for(const p of [post,reply,quote,nested])assert.equal((await api('/tweets/'+p.data.id)).status,404)
 assert.equal((await api(feed)).data.items.length,0)
 console.log('Post replay, ownership, concurrent edits, pagination and deleted ancestor suppression passed')
}
