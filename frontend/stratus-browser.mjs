import {readFileSync as readConfig} from 'node:fs'
const bucket=readConfig('.env','utf8').match(/^STRATUS_BUCKET=(.+)$/m)?.[1].trim()
import {chromium} from 'playwright-core'
import {account} from '../infra/checks.mjs'
import assert from 'node:assert/strict'
let step='start'
async function run(){
 const a=await account(),b=await account()
 const browser=await chromium.launch({channel:'chrome',headless:true})
 try{
  const page=await browser.newPage()
  page.setDefaultTimeout(45000)
  const host=bucket+'-development.zohostratus.in'
  let puts=0
  page.on('response',r=>{
   if(new URL(r.url()).hostname===host&&r.request().method()==='PUT'){
    console.log('Development PUT status',r.status());if(r.ok())puts++
   }
   if(!r.ok()&&r.status()>=400)console.log('Request failed',r.status())
  })
  page.on('console',m=>{if(m.text().includes('CORS policy')) console.log('CORS policy blocked request')})
  await page.context().addCookies([{name:'session',value:a.cookie.split('=')[1],url:'http://127.0.0.1:8080'}])
  await page.goto('http://127.0.0.1:8080')
  for(const ext of ['png','mp4']){
   step=ext+' upload'
   const media=ext==='png'?'img':'video'
   const promise=page.waitForResponse(r=>r.url().endsWith('/api/v1/media')&&r.request().method()==='POST')
   await page.locator('input[type=file]').setInputFiles('target/fixture.'+ext)
   const grant=await (await promise).json()
   assert.ok(new URL(grant.uploadUrl).hostname===host)
   const path=(url,area)=>assert.ok(decodeURIComponent(new URL(url).pathname).endsWith('/users/'+a.id+'/'+area+'/'+grant.id))
   path(grant.uploadUrl,'staging')
   step=ext+' preview'
   await page.locator('form '+media+', [role=alert]').first().waitFor()
   assert.ok(await page.locator('form '+media).count())
   step=ext+' ownership'
   await assert.rejects(b.api('/media/'+grant.id))
   await assert.rejects(b.api('/tweets','POST',{kind:'post',body:'Ownership test',mediaIds:[grant.id]}))
   const state=await a.api('/media/'+grant.id)
   assert.ok((await fetch(state.thumbnailUrl)).ok)
   const unsigned=new URL(state.readUrl);unsigned.search=''
   assert.ok(!(await fetch(unsigned,{redirect:'manual'})).ok)
   step=ext+' publish'
   await page.getByLabel('Post text').fill('Development attachment check '+ext)
   await page.getByRole('button',{name:'Publish'}).click()
   await page.locator('article '+media).first().waitFor()
   await page.waitForFunction(m=>{const el=document.querySelector('article '+m);return m==='img'?el?.naturalWidth>0:el?.videoWidth>0},media)
   step=ext+' cross-viewer download'
   const shared=await b.api('/media/'+grant.id)
   path(shared.readUrl,'ready')
   path(shared.thumbnailUrl,'thumb')
   assert.ok((await fetch(shared.readUrl)).ok)
   assert.ok((await fetch(shared.thumbnailUrl)).ok)
   if(media==='video'){
    step='playback'
    await page.locator('article video').first().evaluate(async el=>{el.muted=true;await el.play()})
    await page.waitForFunction(()=>document.querySelector('article video')?.currentTime>0)
   }
   console.log('PASS',ext,'owner paths and cross-viewer download, preview, ownership, private access, publish and render')
  }
  assert.equal(puts,2)
 }finally{await browser.close()}
}
run().catch(e=>{console.error('Failed step',step,e.name);process.exitCode=1})
