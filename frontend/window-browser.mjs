import {account,pod,until} from '../infra/checks.mjs'
import {chromium} from 'playwright-core'
import assert from 'node:assert/strict'

const hours=Number(process.argv[2])
assert.ok([1,24].includes(hours))
const viewer=await account()
const response=await fetch('http://127.0.0.1:8080/api/v1/trends',{headers:{cookie:viewer.cookie}})
assert.equal(response.status,200)
assert.equal(response.headers.get('X-Trends-Window-Seconds'),String(hours*3600))
assert.ok(Array.isArray(await response.json()))
const browser=await chromium.launch({channel:'chrome',headless:true})
const tag='#window'+crypto.randomUUID().slice(0,8)
const post=await viewer.post(tag)
try{
 const page=await browser.newPage()
 await page.context().addCookies([{name:'session',value:viewer.cookie.split('=')[1],url:'http://127.0.0.1:8080'}])
 await page.goto('http://127.0.0.1:8080')
 const label=hours===1?'Last hour':'Last 24 hours'
 await page.locator('aside').getByText(label,{exact:true}).waitFor({timeout:10000})
 const redis=(...args)=>pod('exec','twitter-local-redis-1','redis-cli','--raw',...args)
 let ttl
 await until(()=>{
   const keys=redis('--scan','--pattern','current:trends:*').split('\n').filter(Boolean)
   const key=keys.find(k=>redis('ZSCORE',k,tag)==='1')
   if(!key)return false
   ttl=Number(redis('TTL',key))
   return true
 },'test post in Redis')
 assert.ok(ttl<=hours*3600+300 && ttl>=hours*3600+270)
 console.log('PASS',label,'array API, header, Chrome label, Redis TTL',ttl)
}finally{
 await browser.close()
 await viewer.api('/tweets/'+post.id,'DELETE')
}
