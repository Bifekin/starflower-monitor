"use strict";
const $=id=>document.getElementById(id);
let token="",timer=null,controller=null,data=null,failures=0,requestId=0;
const states={unknown:"等待读取",growing:"生长中",mature:"已成熟",empty:"空位 · 等待长出",unread:"未读清",kept:"保留 · 不监测",updated:"已采摘 · 等待重读"};
function node(tag,text,cls){const n=document.createElement(tag);if(text!==undefined)n.textContent=text;if(cls)n.className=cls;return n;}
function time(at){return at?new Intl.DateTimeFormat("zh-CN",{timeZone:"Asia/Shanghai",month:"2-digit",day:"2-digit",hour:"2-digit",minute:"2-digit",second:"2-digit",hour12:false}).format(new Date(at)):"尚无读取时间";}
function kg(value){return value===null||value===undefined?"—":`${Number(value).toFixed(2).replace(/0+$/," ").trim().replace(/\.$/,"")}kg`;}
function render(){
  const list=data?.devices||[];const selected=$("device").value;
  $("device").replaceChildren(...list.map(d=>{const o=node("option",d.deviceName);o.value=d.deviceId;return o;}));
  if(list.some(d=>d.deviceId===selected))$("device").value=selected;
  const d=list.find(d=>d.deviceId===$("device").value);$("plants").replaceChildren();$("summary").replaceChildren();
  if(!d){$("summary").append(node("p","等待平板首次上传数据。"));return;}
  const online=d.online;$("connection").textContent=online?"平板在线":"平板暂未更新";$("connection").className=`badge ${online?"online":"offline"}`;
  $("summary").append(node("h2",d.monitoring?"挂机运行中":"当前待命"),node("p",d.status||"等待状态"),node("p",`最后上传：${time(d.receivedAt)}`,"note"));
  if(!online)$("summary").append(node("p","以下保留上次读数，当前状态待平板重新上传。","warning"));

  if(d.queue){
    const qc=node("section",undefined,"card");
    qc.append(node("h2",`任务队列 · ${d.queue.policyLabel||"有序队列"}`),node("p",`▶ ${d.queue.currentTask||"待命"}`,"maturity"));
    for(const item of (d.queue.items||[]))qc.append(node("p",item));
    if(d.queue.recent&&d.queue.recent.length){
      qc.append(node("p","最近完成："+d.queue.recent.slice(0,3).join(" | "),"note"));
    }
    $("plants").append(qc);
  }
  if(d.craft&&d.craft.enabled){
    const cc=node("section",undefined,"card");
    cc.append(node("h2",`自动加工 · ${d.craft.toolName}`),node("p",d.craft.countdown,"weight"),node("p",`已完成 ${d.craft.completedRounds} 轮 · ${d.craft.lastStatus}`,"note"));
    $("plants").append(cc);
  }
  if(d.fruitV2&&d.fruitV2.length){
    for(const p of d.fruitV2){
      const card=node("section",undefined,"card"),heading=node("div",undefined,"plant-title");
      const meta=p.cardType==="single"?`固定单果 · 共 ${p.fruits.length} 颗`:`多果/可变 · 共 ${p.cardCount} 株 ${p.fruits.length} 颗`;
      heading.append(node("h2",p.name),node("span",`${meta} · ≥${kg(p.thresholdKg)}${p.enabled?"":" · 未启用"}`));card.append(heading);
      if(!p.fruits.length){card.append(node("p","暂无读数","note"));}
      for(const f of p.fruits){
        const row=node("div",undefined,"fruit"),values=node("div",undefined,"readings");
        row.style.gridTemplateColumns="92px 1fr";
        row.append(node("span",f.slotLabel,f.aboveThreshold?"slot warning":"slot"));
        if(f.state==="mature"){
          values.append(node("span",kg(f.weight),"weight"),node("span","已成熟","maturity"));
          if(f.aboveThreshold)values.append(node("span","★大果","warning"));
        }else if(f.state==="growing"){
          values.append(node("span",kg(f.weight),"weight"),node("span",f.maturity===null?"—":`${f.maturity}%`,"maturity"),node("span",`估 ${kg(f.estimate)}`,"estimate"));
          if(f.aboveThreshold)values.append(node("span","★达标","warning"));
        }else{
          values.append(node("span",states[f.state]||"待确认","state"));
        }
        row.append(values,node("span",`时间：${time(f.observedAt)}`,"time"));card.append(row);
      }
      $("plants").append(card);
    }
    return;
  }
  for(const p of (d.plants||[])){
    const card=node("section",undefined,"card"),heading=node("div",undefined,"plant-title");heading.append(node("h2",p.name),node("span",`${p.capacity} 个果位 · ${p.mode==="node"?"节点追踪":"重量巡检"}${p.enabled?"":" · 未启用"}`));card.append(heading);
    for(const f of p.fruits){
      const row=node("div",undefined,"fruit"),values=node("div",undefined,"readings");row.append(node("span",f.slot,"slot"));
      if((!f.selected&&p.mode!=="node")||!p.enabled)values.append(node("span",!p.enabled?"未启用":states.kept,"state"));
      else if(["empty","unknown","updated","kept","unread"].includes(f.state))values.append(node("span",states[f.state]||"待确认",f.state==="unread"?"warning":"state"));
      else{values.append(node("span",kg(f.weight),"weight"));values.append(node("span",f.maturity===null?"—":`${f.maturity}%`,"maturity"));values.append(node("span",kg(f.estimate),"estimate"));if(!f.selected)values.append(node("span","仅比对 · 不提醒","state"));}
      row.append(values,node("span",`测算：${time(f.observedAt)}`,"time"));card.append(row);
    }$("plants").append(card);
  }
}
async function refresh(){
  clearTimeout(timer);if(!token||document.hidden)return;
  const id=++requestId;controller?.abort();const active=new AbortController();controller=active;const timeout=setTimeout(()=>active.abort(),8000);
  try{
    const r=await fetch("/api/status",{headers:{Authorization:`Bearer ${token}`},cache:"no-store",signal:active.signal});
    if(id!==requestId)return;
    if(r.status===401){disconnect();$("notice").textContent="同步口令不正确，请重新输入。";return;}
    if(!r.ok)throw new Error("network");const next=await r.json();if(id!==requestId)return;
    data=next;failures=0;$("notice").textContent="";$("login").hidden=true;$("dashboard").hidden=false;render();
  }catch(e){if(id!==requestId)return;failures++;$("notice").textContent="暂时连不上服务器，保留上次读数，稍后重试。";}
  finally{clearTimeout(timeout);if(token&&!document.hidden&&id===requestId)timer=setTimeout(refresh,Math.min(120000,15000*2**Math.min(failures,3)));}
}
function disconnect(){token="";++requestId;controller?.abort();clearTimeout(timer);data=null;$("dashboard").hidden=true;$("login").hidden=false;$("connection").textContent="待连接";$("connection").className="badge";$("token").value="";}
$("connect").addEventListener("submit",e=>{e.preventDefault();token=$("token").value.trim();$("token").value="";refresh();});
$("refresh").addEventListener("click",refresh);$("disconnect").addEventListener("click",disconnect);$("device").addEventListener("change",render);
document.addEventListener("visibilitychange",()=>{if(document.hidden){clearTimeout(timer);++requestId;controller?.abort();}else refresh();});
