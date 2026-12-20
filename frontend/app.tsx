import React,{useState,useEffect,useRef} from 'react'
import {createRoot} from 'react-dom/client'
import './style.css'

export async function api(path:string, method='GET', body?:unknown,version?:number,key=crypto.randomUUID(),onHeaders?:(headers:Headers)=>void){
 const response=await fetch('/api/v1'+path,{method,headers:{'Content-Type':'application/json','X-CSRF':'1','Idempotency-Key':key,...(version?{'If-Match':String(version)}:{})},body:JSON.stringify(body)})
 if(response.status===204)return
 const value=await response.json().catch(()=>({}))
 if(response.status===202&&path==='/users')throw Error('Registration pending. Retry shortly.')
 if(response.status===401 && path!=='/sessions')window.dispatchEvent(new Event('expired'))
 if(!response.ok)throw Error(value.message||response.statusText||'Request failed')
 onHeaders?.(response.headers)
 return value
}
export type Person={id:string,username:string,displayName:string,bio:string,version:number}
function App(){
 const [me,setMe]=useState<Person>(),[signup,setSignup]=useState(false),[error,setError]=useState(''),[busy,setBusy]=useState(true)
 const [inbox,setInbox]=useState(false)
 const [key,setKey]=useState(crypto.randomUUID())
 useEffect(()=>{
  window.addEventListener('expired',()=>setMe(undefined))
  api('/users/me').then(setMe).catch(e=>{if(e.message!=='Unauthorized')setError(e.message)}).finally(()=>setBusy(false))
 },[])
 async function run(fn:()=>Promise<void>){
  setBusy(true);setError('')
  try{await fn()}catch(e){setError((e as Error).message)}finally{setBusy(false)}
 }
 return <><header><strong><svg viewBox="0 0 40 40" aria-hidden="true"><rect width="40" height="40" rx="13" fill="#00665d"/><path d="M8 18Q14 11 20 17T32 16M8 25Q14 18 20 24T32 23" stroke="white" strokeWidth="3.5" fill="none" strokeLinecap="round"/></svg>Current</strong>{me&&<nav><button className="link mobile-trends" onClick={()=>document.querySelector('aside')?.scrollIntoView({behavior:'smooth'})}>Trends</button><button onClick={()=>run(async()=>{await api('/sessions/current','DELETE');setMe(undefined);setSignup(false);setInbox(false)})}>Log out</button></nav>}</header>
 {error&&<p role="alert">{error}</p>}
 {busy&&<p>Loading…</p>}
 {me?<div className="layout"><div className="rail"><details className="profile"><summary><Avatar name={me.displayName}/><b>{me.displayName}</b><small>@{me.username}</small><span>Edit profile</span></summary>
 <form onSubmit={e=>{e.preventDefault();const data=Object.fromEntries(new FormData(e.currentTarget));run(async()=>setMe(await api('/users/me','PATCH',data,me.version)))}}>
 <label>Display name<input name="displayName" required maxLength={80} defaultValue={me.displayName}/></label>
 <label>Bio<textarea name="bio" maxLength={250} defaultValue={me.bio}/></label><button disabled={busy}>Save changes</button></form></details>
 {me.bio&&<p className="bio">{me.bio}</p>}</div><Social me={me} inbox={inbox} setInbox={setInbox}/><Trends/></div>:<section><h1>{signup?'Create your account':'Welcome back'}</h1><p>{signup?'Pick a permanent username and introduce yourself.':'Log in to see posts from people you follow.'}</p>
 <form key={String(signup)} onChange={()=>setKey(crypto.randomUUID())} onSubmit={e=>{
 e.preventDefault();const data=Object.fromEntries(new FormData(e.currentTarget))
 run(async()=>{
 if(signup)await api('/users','POST',data,undefined,key)
 await api('/sessions','POST',{usernameOrEmail:data.username,password:data.password})
 setMe(await api('/users/me'))
 })
 }}>
 <label>{signup?'Username':'Username or email'}<input required name="username" autoComplete="username" pattern={signup?"[a-zA-Z0-9_]{3,30}":undefined} title={signup?"3–30 letters, numbers or underscores":undefined}/></label>
 {signup&&<><label>Email<input required name="email" type="email"/></label><label>Display name<input required name="displayName" maxLength={80}/></label></>}
 <label>Password<input required name="password" type="password" placeholder="At least 10 characters" minLength={10} maxLength={128}/></label>
 <button disabled={busy}>{signup?'Join Current':'Log in'}</button></form>
 <button className="link" onClick={()=>{setSignup(!signup);setError('')}}>{signup?'Already registered? Log in':'Create an account'}</button></section>}</>
}
createRoot(document.getElementById('root')!).render(<App/>)

type Post={mediaIds:string[],id:string,body:string,kind:string,authorId:string,parentId?:string,createdAt:string,version:number}
function Avatar({name}:{name:string}){
 return <span className="avatar" aria-hidden="true">{Array.from(name)[0]?.toUpperCase()}</span>
}
function Social({me,inbox,setInbox}:{me:Person,inbox:boolean,setInbox:(v:boolean)=>void}){
 const [profile,setProfile]=useState(me),[following,setFollowing]=useState(false)
 const [posts,setPosts]=useState<Post[]>([]),[people,setPeople]=useState<Person[]>([])
 const [query,setQuery]=useState(''),[scope,setScope]=useState('tweets')
 const [mode,setMode]=useState('home'),[cursor,setCursor]=useState(''),[error,setError]=useState('')
 const [draft,setDraft]=useState(''),[action,setAction]=useState<{type:string,post:Post}>()
 const [thread,setThread]=useState<Post>(),[busy,setBusy]=useState(false)
 const [attachment,setAttachment]=useState<string>(),[uploading,setUploading]=useState(false)
 const own=profile.id===me.id
 const sentinel=useRef<HTMLButtonElement>(null)
 const [authors,setAuthors]=useState<Record<string,Person>>({})
 const serial=useRef(0)
 const requestKey=useRef(crypto.randomUUID())
 useEffect(()=>{requestKey.current=crypto.randomUUID()},[draft,attachment,action])
 useEffect(()=>{
  const target=sentinel.current
  if(!target||busy||!cursor||error||inbox)return
  const observer=new IntersectionObserver(entries=>{
   if(entries[0]?.isIntersecting){observer.disconnect();run(()=>load(profile,mode,thread,true))}
  },{rootMargin:'180px'})
  observer.observe(target)
  return ()=>observer.disconnect()
 },[cursor,busy,error,inbox,mode])
 useEffect(()=>{
  const missing=Array.from(new Set(posts.map(p=>p.authorId))).filter(id=>id!==me.id&&!authors[id])
  for(const id of missing)api('/users/'+id).then(person=>setAuthors(old=>({...old,[id]:person}))).catch(()=>{})
 },[posts])

 async function run(fn:()=>Promise<void>){
  setBusy(true);setError('')
  try{await fn()}catch(e){setError((e as Error).message)}finally{setBusy(false)}
 }
 async function load(person=profile,tab=mode,parent=thread,more=false){
  const seq=++serial.current
  const searching=tab.startsWith('search/')
  const url=searching?'/'+tab:tab==='home'?'/home':tab==='replies'?'/tweets/'+parent!.id+'/replies':'/users/'+person.id+'/'+tab
  const page=await api(url+(searching?'&':'?')+'limit=10'+(more?'&cursor='+encodeURIComponent(cursor):''))
  const state=person.id!==me.id&&await api('/me/following/'+person.id)
  if(seq!==serial.current)return
  if(!more){setInbox(false);window.scrollTo(0,0)}
  setFollowing(!!state.following);setProfile(person);setMode(tab);setThread(tab==='replies'?parent:undefined)
  if(tab.startsWith('search/tweets')||tab==='home'||tab==='tweets'||tab==='replies'){setPosts(more?[...posts,...page.items]:page.items);setPeople([])}
  else {setPeople(more?[...people,...page.items]:page.items);setPosts([])}
  setCursor(page.nextCursor)
 }
 useEffect(()=>{run(()=>load(me,'home'))},[me])
 const visit=(id:string)=>run(async()=>load(await api('/users/'+id),'tweets'))
 return <>
 <div className="center">
 <div className="toolbar"><button className={mode==='home'&&!inbox?'selected':'link'} onClick={()=>run(()=>load(me,'home'))}>Home</button>
 <button className={own&&mode!=='home'&&!inbox?'selected':'link'} onClick={()=>visit(me.id)}>My posts</button>
 <Inbox visit={visit} open={inbox} toggle={()=>setInbox(!inbox)} show={id=>run(async()=>load(me,'replies',await api('/tweets/'+id)))}/></div>
 {inbox&&error&&<p role="alert">{error}</p>}
 <div hidden={inbox}>
 <form className="search" onSubmit={e=>{e.preventDefault();run(()=>load(me,'search/'+(scope==='users'?'users':'tweets')+'?'+(scope==='tag'?'hashtag':'q')+'='+encodeURIComponent(query.trim())))}}>
 <select aria-label="Search type" value={scope} onChange={e=>setScope(e.target.value)}><option value="tweets">Posts</option><option value="users">People</option><option value="tag">Hashtag</option></select>
 <input required maxLength={120} aria-label="Search query" placeholder={scope==='users'?'Name or username':scope==='tag'?'One hashtag':'Search posts'} value={query} onChange={e=>setQuery(e.target.value)}/>
 <button disabled={busy}>Search</button></form>
 <form className="lookup" onSubmit={e=>{e.preventDefault();const handle=String(new FormData(e.currentTarget).get('handle')).replace(/^@/,'');run(async()=>load(await api('/lookup/'+encodeURIComponent(handle)),'tweets'))}}>
 <input name="handle" placeholder="Find an exact username" aria-label="Username" required/><button>Find</button></form>
 <h2>{mode.startsWith('search/')?'Search results':mode==='home' ?'Home':mode==='replies'?'Conversation':profile.displayName} {!mode.startsWith('search/')&&mode!=='home'&&mode!=='replies'&&<small>@{profile.username}</small>}</h2>
 {!mode.startsWith('search/')&&mode!=='home'&&mode!=='replies'&&<nav className="tabs">{['tweets','followers','following'].map(tab=><button key={tab} className={mode===tab?'selected':'link'} onClick={()=>run(()=>load(profile,tab))}>{tab==='tweets'?'Posts':tab}</button>)}</nav>}
 {!own&&<><p>{profile.bio}</p><button disabled={busy} onClick={()=>run(async()=>{
 await api('/me/following/'+profile.id,following?'DELETE':'PUT');await load()
 })}>{following?'Unfollow':'Follow'}</button></>}
 <form className="composer" onSubmit={e=>{e.preventDefault();run(async()=>{
 if(action?.type==='edit')await api('/tweets/'+action.post.id,'PATCH',{body:draft},action.post.version)
 else await api('/tweets','POST',{body:draft,mediaIds:attachment?[attachment]:[],kind:action?.type||'post',parentId:action?.post.id},undefined,requestKey.current)
 setDraft('');setAttachment(undefined);setAction(undefined);await load(me,'tweets')
 })}}>
 {action&&<div>{action.type} · {action.post.body} <button type="button" className="link" onClick={()=>{setAction(undefined);setDraft('')}}>Cancel</button></div>}
 <textarea required aria-label="Post text" placeholder="What’s happening?" maxLength={280} value={draft} onChange={e=>setDraft(e.target.value)}/>
 {action?.type!=='edit'&&<div>
 {attachment?<><Attachment id={attachment}/><button type="button" className="link" onClick={()=>setAttachment(undefined)}>Remove attachment</button></>:
 <label className="file">＋ Image or video<input type="file" accept="image/png,image/jpeg,video/mp4" disabled={uploading} onChange={e=>{
 const file=e.target.files?.[0];e.target.value=''
 if(file){setUploading(true);setError('');upload(file).then(setAttachment).catch(e=>setError(e.message)).finally(()=>setUploading(false))}
 }}/></label>}{uploading&&<small>Processing attachment…</small>}</div>}
 <nav><small>{draft.length}/280</small><button disabled={busy||uploading||!draft.trim()}>{action?.type==='edit'?'Save edit':'Publish'}</button></nav></form>
 {error&&<p role="alert">{error}</p>}{busy&&<p>Loading…</p>}
 {thread&&<article className="parent"><button className="link" onClick={()=>visit(thread.authorId)}>Original post · View author</button><p>{thread.body}</p>{thread.mediaIds.map(id=><Attachment id={id} key={id}/>)}</article>}
 {people.map(p=><article key={p.id}><button className="link" onClick={()=>visit(p.id)}>{p.displayName} · @{p.username}</button></article>)}
 {!busy&&!posts.length&&!people.length&&<div className="empty"><p>{mode.startsWith('search/')?'No matching results.':'Nothing here yet.'}</p>{mode==='home'&&<small>Write your first post or find someone by username.</small>}</div>}
 {posts.map(p=><article key={p.id}>
 <div className="byline"><button className="link author" onClick={()=>visit(p.authorId)}><Avatar name={p.authorId===me.id?me.displayName:authors[p.authorId]?.displayName||'•'}/>{p.authorId===me.id?'You':authors[p.authorId]?.displayName||'View author'}<small>@{p.authorId===me.id?me.username:authors[p.authorId]?.username}</small></button>
 <time dateTime={p.createdAt}>{new Date(p.createdAt).toLocaleString(undefined,{month:'short',day:'numeric',hour:'numeric',minute:'2-digit'})}</time></div>
 {p.parentId&&<button className="link" onClick={()=>run(async()=>load(profile,'replies',await api('/tweets/'+p.parentId)))}>{p.kind} · View original</button>}
 {p.kind==='quote'&&p.parentId&&<Original id={p.parentId}/>}
 <p>{p.body}</p>{p.mediaIds.map(id=><Attachment key={id} id={id}/>)}<nav>
 {['reply','quote',...(p.authorId===me.id&&p.kind!=='repost'?['edit']:[])].map(type=><button key={type} className="link" onClick={()=>{setAction({type,post:p.kind==='repost'?{...p,id:p.parentId!}:p});setDraft(type==='edit'?p.body:'');document.querySelector<HTMLTextAreaElement>('textarea[aria-label]')?.focus()}}>{type}</button>)}
 <button className="link" onClick={()=>run(()=>load(profile,'replies',p.kind==='repost'?{...p,id:p.parentId!}:p))}>Replies</button>
 {p.authorId===me.id&&p.kind!=='repost'&&<button className="link" onClick={()=>run(async()=>{await api('/tweets/'+p.id,'DELETE');await load()})}>Delete</button>}
 </nav>
 <Reactions id={p.kind==='repost'?p.parentId!:p.id} onUndo={()=>run(()=>load())}/>
 </article>)}
 {cursor&&<button ref={sentinel} disabled={busy} onClick={()=>run(()=>load(profile,mode,thread,true))}>Load more</button>}
 </div></div></>
}

type Stats={liked:boolean,reposted:boolean,likes:number,reposts:number}
function Reactions({id,onUndo}:{id:string,onUndo:()=>void}){
 const ref=useRef<HTMLDivElement>(null)
 const [stats,setStats]=useState<Stats>(),[pending,setPending]=useState(false),[message,setMessage]=useState('')
 const url='/tweets/'+id
 useEffect(()=>{
  let alive=true
  const refresh=()=>api(url+'/engagement').then(value=>{if(alive){setStats(value);setMessage('')}}).catch(()=>{if(alive)setMessage('Counts unavailable')})
  refresh()
  const timer=setInterval(()=>{const box=ref.current?.getBoundingClientRect();if(!document.hidden&&box&&box.top<innerHeight&&box.bottom>0)refresh()},15000)
  return ()=>{alive=false;clearInterval(timer)}
 },[id])
 async function toggle(kind:'like'|'repost',active:boolean){
  setPending(true)
  try{
   await api(url+'/'+kind,active?'DELETE':'PUT')
   const updated:Stats=await api(url+'/engagement')
   setStats(updated);setMessage('')
   if(active&&kind==='repost')onUndo()
   setTimeout(()=>api(url+'/engagement').then(setStats).catch(()=>{}),2800)
  }catch{setMessage('Could not update. Try again.')}finally{setPending(false)}
 }
 return <div className="reactions" ref={ref}>{stats&&<>
 <button disabled={pending} aria-pressed={stats.liked} onClick={()=>toggle('like',stats.liked)}>{stats.liked?'Unlike':'Like'} · {stats.likes}</button>
 <button disabled={pending} aria-pressed={stats.reposted} onClick={()=>toggle('repost',stats.reposted)}>{stats.reposted?'Undo repost':'Repost'} · {stats.reposts}</button>
 </>}{message&&<small role="alert">{message}</small>}</div>
}

function trendPeriod(seconds:number){
 const minutes=seconds/60
 if(minutes===60)return 'Last hour'
 if(minutes%60===0)return 'Last '+minutes/60+' hours'
 return 'Last '+minutes+' minutes'
}
function Trends(){
 const [period,setPeriod]=useState('')
 const [tags,setTags]=useState<{tag:string,count:number}[]>([]),[failed,setFailed]=useState(false)
 useEffect(()=>{
  const update=()=>api('/trends','GET',undefined,undefined,undefined,headers=>{
   const seconds=Number(headers.get('X-Trends-Window-Seconds'))
   setPeriod(seconds>0?trendPeriod(seconds):'')
  }).then(t=>{setTags(t);setFailed(false)}).catch(()=>setFailed(true))
  update()
  const timer=setInterval(update,8000)
  return ()=>clearInterval(timer)
 },[])
 return <aside><button className="link mobile-trends" onClick={()=>window.scrollTo(0,0)}>↑ Back to top</button><h2>Trending now</h2><small>{period}</small>
 {failed?<p>Trends unavailable</p>:!tags.length?<p>No recent hashtags</p>:tags.map(t=><p key={t.tag}>{t.tag} · {t.count}</p>)}</aside>
}

async function upload(file:File){
 const grant=await api('/media','POST',{mime:file.type,size:file.size})
 const res=await fetch(grant.uploadUrl,{method:'PUT',headers:grant.headers,body:file})
 if(!res.ok)throw Error('Upload failed')
 await api('/media/'+grant.id+'/complete','POST')
 for(let i=0;i<120;i++){
  await new Promise(done=>setTimeout(done,1200))
  const media=await api('/media/'+grant.id)
  if(media.status==='ready')return grant.id as string
  if(media.status!=='processing')throw Error('Attachment rejected or unavailable')
 }
 throw Error('Processing timed out')
}
function Attachment({id}:{id:string}){
 const [media,setMedia]=useState<{mime:string,readUrl:string,thumbnailUrl:string}>(),[error,setError]=useState(false)
 useEffect(()=>{
  const load=()=>api('/media/'+id).then(value=>{setMedia(value);setError(false)}).catch(()=>setError(true))
  load()
  const timer=setInterval(load,240000)
  return ()=>clearInterval(timer)
 },[id])
 if(error)return <small>Attachment unavailable</small>
 if(!media)return <small>Loading attachment…</small>
 return media.mime.startsWith('video')?<video controls preload="metadata" src={media.readUrl} poster={media.thumbnailUrl}/>:<img src={media.readUrl} alt="Post attachment" loading="lazy"/>
}
type Notice={id:number,actorId:string,targetId:string,read:boolean,type:string}
function Inbox({visit,open,toggle,show}:{visit:(id:string)=>void,open:boolean,toggle:()=>void,show:(id:string)=>void}){
 const [items,setItems]=useState<Notice[]>([]),[count,setCount]=useState(0),[cursor,setCursor]=useState(''),[error,setError]=useState(false)
 async function load(after=''){
  try{
   const result=await api('/notifications'+(after?'?cursor='+after:''))
   setItems(old=>after?[...old,...result.items]:result.items);setCount(result.unreadCount);setCursor(result.nextCursor);setError(false)
   return result.items[0]?.id||0
  }catch{setError(true);return 0}
 }
 useEffect(()=>{
  let stream:EventSource|undefined,active=true
  load().then(last=>{
   if(!active)return
   stream=new EventSource('/api/v1/notifications/stream?after='+last)
   stream.onmessage=()=>load()
   stream.onerror=()=>setError(true)
   stream.onopen=()=>setError(false)
  })
  return ()=>{active=false;stream?.close()}
 },[])
 return <><button className={open?'selected':'link'} onClick={toggle}>Notifications · {count}</button>
 {open&&<div className="inbox"><h2>Notifications</h2>
 {error&&<p>Reconnecting…</p>}{!items.length&&<p>No notifications yet.</p>}
 {items.map(n=><div className="notice" key={n.id}>
 <button className="link" onClick={()=>n.type==='follow'?visit(n.actorId):show(n.targetId)}><Actor id={n.actorId}/>{({follow:'New follower',like:'Liked your post',reply:'Replied to you',repost:'Reposted your post'} as Record<string,string>)[n.type]}</button>
 {!n.read&&<button onClick={async()=>{try{await api('/notifications/'+n.id+'/read','PUT');await load()}catch{setError(true)}}}>Mark read</button>}</div>)}
 {cursor&&<button onClick={()=>load(cursor)}>More notifications</button>}</div>}</>
}

function Actor({id}:{id:string}){
 const [name,setName]=useState('')
 useEffect(()=>{api('/users/'+id).then(p=>setName('@'+p.username)).catch(()=>{})},[id])
 return <b>{name} </b>
}
function Original({id}:{id:string}){
 const [post,setPost]=useState<Post>()
 useEffect(()=>{api('/tweets/'+id).then(setPost).catch(()=>setPost(undefined))},[id])
 return post?<blockquote><Actor id={post.authorId}/>{post.body}{post.mediaIds.map(id=><Attachment id={id} key={id}/>)}</blockquote>:null
}
