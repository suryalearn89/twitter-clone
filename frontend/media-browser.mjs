import {execFileSync as checkStorage} from 'node:child_process'
checkStorage('podman',['exec','twitter-local-app-1','sh','-c','test -z "$OBJECT_PROVIDER" || test "$OBJECT_PROVIDER" = local'],{stdio:'ignore'})
import {chromium} from 'playwright-core'
import {account} from '../infra/checks.mjs'
import assert from 'node:assert/strict'
const a=await account(),b=await account(),browser=await chromium.launch({channel:'chrome',headless:true})
try{
 const page=await browser.newPage({viewport:{width:390,height:844}})
 page.setDefaultTimeout(20000)
 await page.context().addCookies([{name:'session',value:a.cookie.split('=')[1],url:'http://127.0.0.1:8080'}])
 await page.goto('http://127.0.0.1:8080')
 await page.locator('input[type=file]').setInputFiles('target/fixture.png')
 await page.locator('form img').waitFor()
 await page.getByLabel('Post text').fill('Photo in browser')
 await page.getByRole('button',{name:'Publish'}).click()
 await page.locator('article img').waitFor()
 await page.waitForFunction(()=>document.querySelector('article img')?.naturalWidth>0)
 await b.api('/me/following/'+a.id,'PUT')
 await page.getByText('Notifications · 1').click()
 await page.getByText('Mark read').click()
 await page.getByText('Notifications · 0').waitFor()
 assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth))
 console.log('PASS Chrome direct image upload, publish, SSE notification and mark read')
}finally{await browser.close()}
