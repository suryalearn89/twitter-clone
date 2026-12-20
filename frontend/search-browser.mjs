import {account,until} from '../infra/checks.mjs'
import {chromium} from 'playwright-core'
import assert from 'node:assert/strict'
const a=await account(),b=await account()
const tag='web'+crypto.randomUUID().slice(0,8)
await b.api('/users/me','PATCH',{displayName:'River '+tag,bio:''})
await b.post('Nightfall '+tag+' #'+tag)
await until(async()=> (await a.api('/search/tweets?hashtag='+tag)).items.length===1,'indexing')
const browser=await chromium.launch({channel:'chrome',headless:true})
try{
 const page=await browser.newPage({viewport:{width:360,height:800}})
 page.setDefaultTimeout(12000)
 await page.context().addCookies([{name:'session',value:a.cookie.split('=')[1],url:'http://127.0.0.1:8080'}])
 await page.goto('http://127.0.0.1:8080')
 async function search(scope,q){
  await page.getByLabel('Search type').selectOption(scope)
  await page.getByLabel('Search query').fill(q)
  const result=page.waitForResponse(r=>r.url().includes('/api/v1/search/'))
  await page.getByRole('button',{name:'Search',exact:true}).click()
  assert.equal((await result).status(),200)
 }
 await search('users',tag)
 await page.locator('article').filter({hasText:b.username}).waitFor()
 await search('tweets','Nightfall '+tag)
 await page.locator('article').filter({hasText:tag}).waitFor()
 await search('tag',tag+'extra')
 await page.getByText('No matching results.').waitFor()
 await search('tag','#'+tag)
 await page.locator('article').filter({hasText:tag}).waitFor()
 assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth))
 console.log('PASS mobile Chrome people, text, exact hashtag and empty state')
}finally{await browser.close()}
