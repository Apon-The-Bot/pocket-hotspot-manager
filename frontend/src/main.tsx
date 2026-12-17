import React,{useEffect,useState} from "react"
import {createRoot} from "react-dom/client"
import "./style.css"

const secret=location.hash.slice(1)
const embedded=location.origin==="https://appassets.androidplatform.net"
if(!embedded)history.replaceState(null,"","/")
let serial=0
const pending=new Map<number,(reply:any)=>void>()
const connected=new Promise<MessagePort>(resolve=>{
 if(!embedded)return
 window.addEventListener("message",event=>{
  if(event.data!=="pocket"||!event.ports[0])return
  const channel=event.ports[0]
  channel.onmessage=event=>{
   const reply=JSON.parse(event.data)
   pending.get(reply.id)?.(reply)
  }
  resolve(channel)
 })
})
const presets=[
 {name:"Very slow",down:256,up:128},{name:"Basic",down:1000,up:512},
 {name:"Normal",down:2000,up:1000},{name:"Fast",down:5000,up:2000},
 {name:"Unlimited",down:0,up:0}]
type Profile=typeof presets[number]
type Peer={mac:string,systemBlocked?:boolean,online?:boolean,name?:string,hostname?:string,live?:{hostname?:string,state?:string,ip?:string,since?:number,lastIp?:string},rx?:number,tx?:number,quota?:number,total?:boolean,block?:boolean,managed?:boolean,blocked?:boolean,exhausted?:boolean,down?:number,up?:number,dr?:number,ur?:number,offeredDown?:number,offeredUp?:number}
type State={attempts?:number,devices:Peer[],status:string,engine:string,ap:string,count:number,events:[number,string][],days:[string,number,number][],profiles:Profile[],enabled:boolean,restart:boolean,error:string,gap:string,scan:number,sample:number}
const api=async(body?:object)=>{
 if(embedded)return new Promise<any>((resolve,reject)=>{
  const id=++serial
  const clock=setTimeout(()=>{pending.delete(id);reject(Error("Service is not responding. Reopen the app."))},5000)
  pending.set(id,reply=>{
   clearTimeout(clock);pending.delete(id)
   if(reply.error)reject(Error(reply.error));else resolve(reply.value)
  })
  connected.then(channel=>{if(pending.has(id))channel.postMessage(JSON.stringify({id,body}))})
 })
 const result=await fetch(body?"/api/control":"/api/status",{method:body?"POST":"GET",
 headers:{Authorization:"Bearer "+secret,"Content-Type":"application/json"},body:body?JSON.stringify(body):undefined})
 const data=await result.json()
 if(!result.ok)throw Error(data.message||"Command failed")
 return data
}
function bytes(n=0){
 const i=Math.min(4,Math.max(0,Math.floor(Math.log10(n||1)/3)))
 return (n/1000**i).toFixed(i?2:0)+" "+["B","KB","MB","GB","TB"][i]
}
const speed=(n?:number)=>n==null?"—":n>=125000?(n/125000).toFixed(2)+" Mbps":Math.round(n*.008)+" Kbps"
const limit=(n?:number)=>n?n>=1000?n/1000+" Mbps":n+" Kbps":"Unlimited"
const used=(p:Peer)=>(p.rx||0)+(p.total?p.tx||0:0)
const when=(n:number)=>n?new Date(n).toLocaleTimeString([], {hour:"2-digit",minute:"2-digit",second:"2-digit"}):"—"
function Icon({i}:{i:number}){
 return <svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round"><path d={[
 "M3 3h7v7H3zM14 3h7v7h-7zM3 14h7v7H3zM14 14h7v7h-7z",
 "M4 4h9v16H4zM8 17h1M17 7h4v10h-4",
 "M4 19V13M10 19V5M16 19V9M22 19V2",
 "M3 7h4m4 0h10M3 17h10m4 0h4M7 4h4v6H7zM13 14h4v6h-4z",
 "M4 9c4-5 12-5 16 0M7 13c3-3 7-3 10 0M10 17c1-1 3-1 4 0M12 20v.2",
 "M5 3h14v18H5zM8 8h8M8 12h8M8 16h5"
 ][i]}/></svg>
}
function Input({title,value,on}:{title:string,value:number,on:(n:number)=>void}){
 return <label>{title}<input type="number" inputMode="numeric" min="0" placeholder="0" value={value||""} onChange={e=>on(+e.target.value)}/></label>
}
function Check({label,value,on}:{label:string,value?:boolean,on:(b:boolean)=>void}){
 return <label className="check"><input type="checkbox" checked={!!value} onChange={e=>on(e.target.checked)}/>{label}</label>
}
const connection=(p:Peer)=>p.online===true?"Online":p.online===false?"Offline":"Checking…"
const hostname=(p:Peer)=>p.live?.hostname||p.hostname
const displayName=(p:Peer)=>p.name||hostname(p)||"Device · "+p.mac.slice(-8).toUpperCase()
function Edit({p,profiles,send,close}){
 const [form,set]=useState({name:p.name||"",down:p.down||0,up:p.up||0,mb:(p.quota||0)/1e6,total:p.total??true,block:!!p.block,managed:p.managed??(p.online===true)})
 const change=(key:string,value:any)=>set(f=>({...f,[key]:value}))
 const submit=async req=>{if(await send({...req,mac:p.mac}))close()}
 return <div className="shade"><section className="sheet" role="dialog" aria-modal="true" aria-label="Device controls">
 <div className="row"><h2>Device controls</h2><button onClick={close}>Close</button></div>
 <b style={{overflowWrap:"anywhere"}}>{displayName(p)}</b>
 {p.name&&hostname(p)&&<p>Hotspot name · {hostname(p)}</p>}
 <p className="mono">{p.mac} · {p.live?.ip||p.live?.lastIp||connection(p)}</p>
 {p.systemBlocked&&<aside>Blocked by Android. Remove this block in the phone’s hotspot settings.</aside>}
 <label>Device name<input maxLength={40} value={form.name} placeholder={hostname(p)||"Add a label"} onChange={e=>change("name",e.target.value)}/></label>
 <Check label="Manage and meter this device" value={form.managed} on={v=>change("managed",v)}/>
 <fieldset disabled={!form.managed}>
 <h3>Speed profile</h3><div className="chips">{profiles.map((r,i)=><button key={i} className={form.down===r.down&&form.up===r.up?"chosen":""} onClick={()=>set({...form,down:r.down,up:r.up})}>{r.name}</button>)}</div>
 <div className="pair"><Input title="↓ Kbps" value={form.down} on={v=>change("down",v)}/><Input title="↑ Kbps" value={form.up} on={v=>change("up",v)}/></div>
 <p>1000 Kbps = 1 Mbps. Use 0 for unlimited.</p>
 <p>Before limit includes traffic later dropped. Passed shows what crossed the rule. Short bursts can exceed the average. Videos may keep playing from a buffer or at lower quality.</p>
 <h3>Data quota</h3>
 <div className="chips">{[100,250,500,1000,2000,5000,10000,0].map(n=><button className={form.mb===n?"chosen":""} key={n} onClick={()=>change("mb",n)}>{n>=1000?n/1000+" GB":n?n+" MB":"Unlimited"}</button>)}</div>
 <Input title="Custom quota in MB" value={form.mb} on={v=>change("mb",v)}/>
 <Check label="Count uploads too" value={form.total} on={v=>change("total",v)}/>
 <p>{bytes(used({...p,total:form.total}))} counted. Usage includes local Wi-Fi traffic. A quota may overshoot between samples.</p>
 <Check label="Block network traffic" value={form.block} on={v=>change("block",v)}/>
 </fieldset>
 <p>Blocking keeps Wi-Fi association. Only select your intended MAC. A private MAC change creates a new identity.</p>
 <button className="primary" onClick={()=>submit({action:"save",...form})}>Save settings</button>
 {p.managed&&<div className="chips">{p.blocked&&<button onClick={()=>submit({action:"unblock"})}>{p.exhausted?"Unblock & remove quota":"Unblock"}</button>}
 <button onClick={()=>submit({action:"reset"})}>Reset usage</button></div>}
 </section></div>
}
function Device({p,edit}:{p:Peer,edit:()=>void}){
 const quota=p.quota||0, consumed=used(p)
 return <button className="tile" onClick={edit}>
 <div className="row"><b>{displayName(p)}</b>
 <span className={p.online?"badge online":"badge offline"}>{connection(p)}</span></div>
 {p.systemBlocked&&<span className="badge red">Blocked by Android</span>}
 {p.managed&&p.blocked&&<span className="badge red">{p.exhausted?"Quota reached":"Blocked"}</span>}
 <div className="mono">{p.name&&hostname(p)&&p.name!==hostname(p)&&<>{hostname(p)}<br/></>}{p.mac}{p.live?.ip?" · "+p.live.ip:p.live?.lastIp?" · Last IP "+p.live.lastIp:""}</div>
 {p.managed?<><div className="rate-grid">
 <small>Speed</small><small>↓ Download</small><small>↑ Upload</small>
 <span>Limit</span><span>{limit(p.down)}</span><span>{limit(p.up)}</span>
 {p.online&&!p.blocked&&!!(p.down||p.up)&&<><small>Before limit</small><small>{speed(p.offeredDown)}</small><small>{speed(p.offeredUp)}</small></>}
 <strong>Passed</strong><strong>{speed(p.dr)}</strong><strong>{speed(p.ur)}</strong>
 </div>
 <p>↓ {bytes(p.rx)} · ↑ {bytes(p.tx)} · {bytes((p.rx||0)+(p.tx||0))} total</p>
 {quota>0&&<><progress value={Math.min(consumed,quota)} max={quota}/><small>{bytes(Math.max(0,quota-consumed))} left of {bytes(quota)}</small></>}
 </>:<p>Set speed, quota or block ›</p>}
 {p.online&&p.live?.since&&<small>Online since {when(p.live.since)}</small>}
 </button>
}
function Settings({data,profiles,send}){
 const [list,set]=useState<Profile[]>(profiles)
 const update=(i,key,val)=>set(list.map((p,j)=>i===j?{...p,[key]:val}:p))
 return <>
 <section className="panel">
 <h2>Network service</h2>
 <Check label="Enforce saved policies" value={data.enabled} on={enabled=>send({action:"settings",enabled,restart:data.restart})}/>
 <Check label="Start after reboot" value={data.restart} on={restart=>send({action:"settings",restart,enabled:data.enabled})}/>
 <p>Auto start {data.restart?"on":"off"} · After first unlock. Requires Magisk access. Pausing leaves usage gaps.</p>
 <p>Wi-Fi {data.ap||"—"} · Last scan {when(data.scan)}<br/>Last meter sample {when(data.sample)}</p>
 <button onClick={()=>send({action:"refresh"})}>Refresh now</button>
 </section><section className="panel"><h2>Speed presets</h2><p>Changes affect future selections. Use 0 for unlimited.</p>
 {list.map((p,i)=><div className="preset" key={i}>
 <label>Name<input value={p.name} maxLength={30} onChange={e=>update(i,"name",e.target.value)}/></label>
 <Input title="↓ Kbps" value={p.down} on={v=>update(i,"down",v)}/><Input title="↑ Kbps" value={p.up} on={v=>update(i,"up",v)}/>
 </div>)}
 <button className="primary" onClick={()=>send({action:"profiles",profiles:list})}>Save presets</button></section></>
}
function Logs({data,send}:{data:State,send:(req:object)=>Promise<boolean>}){
 const [errors,filter]=useState(false)
 const problem=(s:string)=>/error|failed|interrupted|incomplete|missing|timeout|in use|denied|mismatch/i.test(s)
 const events=data.events.filter(([,s])=>!errors||problem(s))
 return <>
 <section className="panel"><h2>Diagnostics</h2>
 <p>{data.ap||"No interface"} · {data.count} online · {data.devices.filter(d=>d.managed).length} managed</p>
 <p>Last scan {when(data.scan)}<br/>Last traffic sample {when(data.sample)} · {data.attempts||0} retries</p>
 {data.error?.includes("priority")&&<p>Another rule occupies priority 1. Unrecognized filters are left in place. Check other traffic managers before retrying.</p>}
 {data.gap&&!data.error&&(data.engine.startsWith("Active")||data.engine==="Idle")&&
 <><p>Earlier usage gap · {data.gap}</p><p>Acknowledging keeps usage and log entries.</p>
 <button onClick={()=>send({action:"ackGap"})}>Acknowledge gap</button></>}
 </section>
 <section className="panel"><h2>Network log</h2>
 <div className="chips">{["All events","Problems"].map((label,i)=><button key={label} className={errors===!!i?"chosen":""} onClick={()=>filter(!!i)}>{label}</button>)}</div>
 <p>Latest 150 events on this phone. Hide device details before sharing.</p>
 {events.map(([t,s],i)=><div className="log" key={i}><small>{new Date(t).toLocaleString()}</small><div className={problem(s)?"red":""}>{s}</div></div>)}
 {!events.length&&<p>No matching events.</p>}</section></>
}
function App(){
 const [data,setData]=useState<State|null>(null),[tab,go]=useState(0),[q,search]=useState(""),[filter,choose]=useState("All")
 const [edit,open]=useState<Peer|null>(null),[network,err]=useState(""),[note,say]=useState("")
 const gesture=React.useRef<{x:number,y:number}|null>(null)
 const indicator=React.useRef<HTMLDivElement>(null)
 const busy=React.useRef(false)
 const [phase,setPhase]=useState<"idle"|"spinning"|"success"|"leaving">("idle")
 useEffect(()=>{
  if(phase!=="success"&&phase!=="leaving")return
  const timer=phase==="success"?setTimeout(()=>setPhase("leaving"),700):setTimeout(()=>setPhase("idle"),280)
  return()=>clearTimeout(timer)
 },[phase])
 function cancelSwipe(){
  gesture.current=null
  indicator.current?.style.removeProperty("--pull")
 }
 function startSwipe(e:React.TouchEvent){
  cancelSwipe()
  if(tab>=2||edit||busy.current||window.scrollY>1||e.touches.length!==1||(e.target as HTMLElement).closest("input,nav,select"))return
  if(phase==="success"||phase==="leaving")setPhase("idle")
  const t=e.touches[0]
  gesture.current={x:t.clientX,y:t.clientY}
 }
 function progress(t:React.Touch){
  const start=gesture.current
  if(!start||!t||busy.current||window.scrollY>1)return 0
  const dy=t.clientY-start.y
  return dy>Math.abs(t.clientX-start.x)*2?Math.min(1,dy/80):0
 }
 function moveSwipe(e:React.TouchEvent){
  if(!gesture.current)return
  if(e.touches.length!==1||window.scrollY>1)return cancelSwipe()
  indicator.current?.style.setProperty("--pull",String(progress(e.touches[0])))
 }
 function endSwipe(e:React.TouchEvent){
  const ready=!e.touches.length&&progress(e.changedTouches[0])===1
  cancelSwipe()
  if(ready)send({action:"refresh"})
 }
 const refresh=()=>api().then(d=>{setData(d);err("")}).catch(e=>err(e.message))
 useEffect(()=>{refresh();const id=setInterval(()=>{if(!document.hidden)refresh()},2500);return()=>clearInterval(id)},[])
 useEffect(()=>{window.scrollTo(0,0)},[tab])
 useEffect(()=>{const id=setTimeout(()=>say(""),4500);return()=>clearTimeout(id)},[note])
 async function send(req){
  const scan=req.action==="refresh"
  if(scan&&busy.current)return false
  if(scan){busy.current=true;setPhase("spinning");say("Refreshing…")}
  try{
   await api(req)
   if(scan){
    for(let i=0;i<16;i++){
     await new Promise(resolve=>setTimeout(resolve,380))
     const next=await api()
     setData(next);err("")
     if(next.scan!==data?.scan){
      setPhase("success");say("Updated");return true
     }
    }
    say("Still checking hotspot…")
   }else{say(req.action==="ackGap"?"Gap acknowledged":"Saved · check service status");await refresh()}
   return true
  }catch(e){say(e.message);return false}
  finally{if(scan){busy.current=false;setPhase(p=>p==="spinning"?"idle":p)}}
 }
 if(!data)return <main><h1>Pocket Hotspot</h1><p>{network||"Starting local service…"}</p><button onClick={refresh}>Retry</button></main>
 const profiles=data.profiles.length?data.profiles:presets
 const controlled=data.devices.filter(p=>p.managed)
 const sum=(key:string)=>controlled.reduce((n,p)=>n+(p[key]||0),0)
 const currentError=network||data.error
 const pages=["Overview","Devices","Usage","Settings","Logs"]
 const rank=(p:Peer)=>p.online?0:p.online===false?2:1
 const devices=[...data.devices].sort((a,b)=>rank(a)-rank(b))
 const list=devices.filter(p=>(filter==="All"||filter==="Managed"&&p.managed||filter==="Blocked"&&(p.systemBlocked||p.managed&&p.blocked)||filter===connection(p))&&[p.mac,displayName(p),hostname(p),p.live?.ip,p.live?.lastIp].join(" ").toLowerCase().includes(q.toLowerCase()))
 return <main onTouchStart={startSwipe} onTouchMove={moveSwipe} onTouchEnd={endSwipe} onTouchCancel={cancelSwipe}>
 <div ref={indicator} className={`pull ${phase==="leaving"?"success leaving":phase}`} aria-hidden="true">
  <svg width="26" height="26" viewBox="0 0 28 28" fill="none" strokeWidth="3">
   {phase==="success"||phase==="leaving"?<path d="M5 14l6 6L23 8" pathLength="1" stroke="currentColor" strokeLinecap="round" strokeLinejoin="round"/>:<>
   <circle cx="14" cy="14" r="11" stroke="var(--edge)"/>
   <circle cx="14" cy="14" r="11" stroke="currentColor" strokeLinecap="round" pathLength="100" strokeDasharray="100"/>
   </>}
  </svg>
 </div>
 <header><div className="brand"><Icon i={4}/>Pocket Hotspot</div><button onClick={()=>send({action:"refresh"})}>↻ Refresh</button></header>
 <h1>{pages[tab]}</h1>
 {currentError&&<aside role="alert">{currentError} {tab!==4&&<button className="log-link" onClick={()=>go(4)}>View logs</button>}</aside>}
 <div className="row line"><span>{data.status} {data.ap}</span><strong>{data.enabled?data.engine:"Paused"}</strong></div>
 {tab===0&&<>
 <section className="hero">
 <div className="row"><div><small>ONLINE</small><div className="big">{data.count}</div></div><div className="radio"><Icon i={4}/></div></div>
 <div className="pair"><div><small>↓ Download</small><b>{speed(controlled.some(p=>p.dr!=null)?sum("dr"):undefined)}</b></div><div><small>↑ Upload</small><b>{speed(controlled.some(p=>p.ur!=null)?sum("ur"):undefined)}</b></div></div>
 <p>{bytes(sum("rx")+sum("tx"))} recorded · {controlled.length} managed</p>
 </section>
 <div className="row"><h2>Wi-Fi devices</h2><button onClick={()=>go(1)}>See all ›</button></div>
 <p>Pull down from the top to refresh. Online devices are connected to this hotspot.</p>
 {devices.slice(0,5).map(p=><Device key={p.mac} p={p} edit={()=>open(p)}/>)}</>}
 {tab===1&&<><input placeholder="Find name, MAC or IP" aria-label="Search devices" value={q} onChange={e=>search(e.target.value)}/>
 {filter==="Blocked"&&<p>Includes Android hotspot blocks and Pocket Hotspot rules.</p>}
 <div className="chips">{["All","Online","Offline","Managed","Blocked"].map(f=><button key={f} className={f===filter?"chosen":""} onClick={()=>choose(f)}>{f}</button>)}</div>
 {list.map(p=><Device key={p.mac} p={p} edit={()=>open(p)}/>)}
 {!list.length&&data.devices.length>0&&<p>No matching addresses.</p>}</>}
 {tab<2&&!data.devices.length&&<section className="panel"><h2>Waiting for Wi-Fi clients</h2><p>Enable tethering, connect a device and start a transfer. In Magisk grant Superuser to Pocket Hotspot, then refresh.</p></section>}
 {tab===2&&<><section className="panel"><h2>Daily traffic</h2><p>Recorded Wi-Fi traffic · resets keep history</p>
 {data.days.map(([date,d,u])=><div className="log" key={date}><b>{date}</b><p>↓ {bytes(d)}　↑ {bytes(u)}</p><progress value={d+u} max={Math.max(...data.days.map(r=>r[1]+r[2]))}/></div>)}
 {!data.days.length&&<p>No metered traffic yet.</p>}</section>
 <section className="panel"><h2>Activity</h2>{data.events.map(([t,s],i)=><div className="log" key={i}><small>{new Date(t).toLocaleString()}</small><div>{s}</div></div>)}{!data.events.length&&<p>No activity yet.</p>}</section></>}
 {tab===4&&<Logs {...{data,send}}/>}
 {tab===3&&<Settings {...{data,profiles,send}}/>}
 <nav>{pages.map((page,i)=><button key={i} className={tab===i?"current":""} onClick={()=>go(i)}><Icon i={i===4?5:i}/>{page}</button>)}</nav>
 {edit&&<Edit p={edit} profiles={profiles} send={send} close={()=>open(null)}/>}
 {note&&<div className="notice" role="status">{note}</div>}
 </main>
}
createRoot(document.getElementById("root")!).render(<App/>)
