import assert from 'node:assert/strict'
import {execFileSync} from 'node:child_process'
export const pod=(...args)=>execFileSync('podman',args,{encoding:'utf8',timeout:60000}).trim()
export const sql=q=>pod('exec','twitter-local-registry-1','sh','-c','MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -N -uroot registry -e "$1"','sh',q)
export const sleep=ms=>new Promise(done=>setTimeout(done,ms))
export async function until(fn,description,seconds=45){
 for(let i=0;i<seconds*2;i++){if(await fn())return;await sleep(500)}
 throw Error('Timeout: '+description)
}
export async function account(){
 const username='test'+crypto.randomUUID().slice(0,8),password=crypto.randomUUID()
 let cookie=''
 async function api(path,method='GET',body){
  const r=await fetch('http://127.0.0.1:8080/api/v1'+path,{method,headers:{cookie,'X-CSRF':'1','Content-Type':'application/json','If-Match':'1','Idempotency-Key':crypto.randomUUID()},body:JSON.stringify(body)})
  if(r.headers.has('set-cookie'))cookie=r.headers.get('set-cookie').split(';')[0]
  if(!r.ok)throw Error(path+' '+r.status+' '+await r.text())
  return [202,204].includes(r.status)?null:r.json()
 }
 const {id}=await api('/users','POST',{username,email:username+'@example.org',displayName:username,password})
 await api('/sessions','POST',{usernameOrEmail:username,password})
 return {id,api,cookie,username,post:(body,kind='post',parentId=null)=>api('/tweets','POST',{body,kind,parentId}),home:async()=> (await api('/home?limit=50')).items.map(x=>x.id)}
}
export async function restart(){
 pod('restart','twitter-local-app-1')
 await until(async()=>{try{return (await fetch('http://127.0.0.1:8080/health')).ok}catch{return false}},'app startup')
}
