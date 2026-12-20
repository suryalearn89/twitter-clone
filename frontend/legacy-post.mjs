import {account,sql} from '../infra/checks.mjs'
import {chromium} from 'playwright-core'
import assert from 'node:assert/strict'
async function run(){
 const viewer=await account()
 const id=sql("SELECT post_id FROM uploads WHERE provider='local' AND status='ready' AND post_id IS NOT NULL ORDER BY created DESC LIMIT 1")
 const post=await viewer.api('/tweets/'+id)
 const author=await viewer.api('/users/'+post.authorId)
 const browser=await chromium.launch({channel:'chrome',headless:true})
 try{
  const page=await browser.newPage()
  let mediaRequests=0
  page.on('request',r=>{if(r.url().includes('/api/v1/media/'))mediaRequests++})
  await page.context().addCookies([{name:'session',value:viewer.cookie.split('=')[1],url:'http://127.0.0.1:8080'}])
  await page.goto('http://127.0.0.1:8080')
  await page.getByLabel('Username',{exact:true}).fill(author.username)
  await page.getByRole('button',{name:'Find',exact:true}).click()
  await page.locator('article').filter({hasText:post.body}).first().waitFor()
  assert.equal(await page.getByRole('alert').count(),0)
  assert.equal(mediaRequests,0)
  console.log('PASS Chrome legacy text without broken media requests')
 }finally{await browser.close()}
}
run().catch(e=>{console.error('Legacy browser check failed',e.name);process.exitCode=1})
