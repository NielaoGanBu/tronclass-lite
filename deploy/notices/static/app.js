"use strict";
const $ = id => document.getElementById(id);
const states = {draft:"草稿", published:"生效中", expired:"已到期", withdrawn:"已撤回"};
let csrf = "", active = null, rows = [], filter = "all", offset = 0, total = 0;
let dirty = false, busy = false, confirmation = null, clockOffset = 0, messageTimer, sessionTimer;
const now = () => Date.now() + clockOffset;
const localInput = ms => new Date(ms + 8*3600000).toISOString().slice(0,16);
const dateText = ms => ms ? localInput(ms).replace("T"," ") : "未设置";
const deadline = () => Date.parse($("expires").value + ":00+08:00");
const target = row => ({id:row.id, revision:row.revision});
const narrow = () => matchMedia("(max-width:760px)").matches;
const desktop = matchMedia("(min-width:761px)");
const setText = (id, value) => { $(id).textContent = value; };

function flash(message, error = false) {
  clearTimeout(messageTimer);
  $("status").classList.toggle("error",error);
  setText("status",message);
  if (message) messageTimer = setTimeout(() => setText("status",""),error ? 6500 : 3600);
}

function showList(value) {
  $("workspace").classList.toggle("show-records",value);
  setText("toggle-history",value ? "返回编辑" : "草稿与历史");
  if (narrow()) window.scrollTo(0,0);
}

function lock() {
  clearTimeout(sessionTimer);
  csrf = ""; active = null; rows = []; dirty = false;
  $("review").close(); $("test").close();
  $("compose").reset(); $("login").reset();
  $("records").replaceChildren();
  $("search").value = "";
  ["sample-title","sample-body","review-headline","review-body","review-link","sample-link","test-code"].forEach(id => setText(id,""));
  $("workspace").hidden = $("admin-tools").hidden = true;
  $("access").hidden = false;
  $("password").focus();
}

async function call(op, payload) {
  const write = payload !== undefined;
  const headers = {Accept:"application/json"};
  if (write) {
    headers["Content-Type"] = "application/json";
    if (csrf) headers["X-Notice-CSRF"] = csrf;
  }
  const abort = new AbortController();
  const timer = setTimeout(() => abort.abort(),15000);
  let response, data;
  try {
    response = await fetch("api/" + op, {
      method:write ? "POST" : "GET", headers, credentials:"same-origin", cache:"no-store", mode:"same-origin",
      redirect:"error", signal:abort.signal, body:write ? JSON.stringify(payload) : undefined
    });
    data = await response.json();
  } catch {
    throw new Error("无法连接管理服务。请检查网络并刷新记录，确认上次操作的结果。");
  } finally {
    clearTimeout(timer);
  }
  if (response.status === 401) lock();
  if (!response.ok) throw new Error(data.error || "操作未完成，请重试。");
  if (data.csrf) csrf = data.csrf;
  clearTimeout(sessionTimer);
  sessionTimer = setTimeout(() => {
    lock(); flash("登录超时，请重新登录。",true);
  },1800000);
  return data;
}

async function perform(action) {
  if (busy) return;
  busy = true;
  document.body.setAttribute("aria-busy","true");
  const controls = [...document.querySelectorAll("button:not(:disabled)")];
  controls.forEach(b => b.disabled = true);
  const readOnly = $("fields").disabled;
  $("fields").disabled = true;
  try {
    flash("");
    await action();
  } catch (err) {
    if ($("review").open) setText("review-error",err.message);
    else flash(err.message,true);
  } finally {
    busy = false;
    document.body.removeAttribute("aria-busy");
    controls.forEach(b => b.disabled = false);
    $("fields").disabled = active ? active.status !== "draft" : readOnly;
    $("commit").disabled = !$("ack").checked;
    $("previous").disabled = offset === 0;
    $("next").disabled = offset + 50 >= total;
  }
}

function renderList() {
  $("records").replaceChildren();
  const term = $("search").value.trim().toLowerCase();
  const visible = rows.filter(row => {
    const ok = filter === "all" || filter === row.status ||
      (filter === "ended" && ["withdrawn","expired"].includes(row.status));
    return ok && (row.title+"\n"+row.body).toLowerCase().includes(term);
  });
  for (const item of visible) {
    const row = document.createElement("button");
    row.type = "button"; row.className = "record";
    row.setAttribute("aria-current",String(item.id === active?.id));
    const title = document.createElement("strong");
    title.textContent = item.title;
    const meta = document.createElement("small");
    const badge = document.createElement("span"), updated = document.createElement("time");
    badge.dataset.state = item.status; badge.textContent = states[item.status];
    updated.textContent = dateText(item.savedAtMs).slice(5);
    meta.append(badge,updated); row.append(title,meta);
    row.onclick = () => { if (!busy && canLeave()) select(item); };
    $("records").append(row);
  }
  if (!visible.length) {
    const empty = document.createElement("p");
    empty.textContent = total ? "本页没有匹配的通知。" : "保存第一份草稿后，可从这里继续编辑。";
    $("records").append(empty);
  }
  setText("page-info",Math.floor(offset/50)+1+" / "+Math.max(1,Math.ceil(total/50))+" 页");
  $("previous").disabled = offset === 0;
  $("next").disabled = offset + 50 >= total;
}

async function load(start = 0) {
  const data = await call("state?offset="+start);
  clockOffset = data.serverTimeMs - Date.now();
  rows = data.rows; total = data.total; offset = start;
  $("access").hidden = true;
  $("workspace").hidden = $("admin-tools").hidden = false;
  renderList();
}

function canLeave() {
  return !dirty || window.confirm("草稿尚未保存。放弃本次修改吗？");
}

function preview() {
  const title = $("title").value, body = $("body").value, link = $("url").value.trim();
  setText("title-count",title.length+" / 60");
  setText("body-count",body.length+" / 1800");
  setText("sample-title",title.trim() || "通知标题");
  setText("sample-body",body.trim() || "在左侧或上方填写正文，此处会同步显示手机预览。");
  setText("sample-expiry",dateText(deadline()));
  $("sample-link").hidden = !link;
  setText("sample-link",link);
  setText("save-state",dirty ? "有未保存的修改" :
    active?.savedAtMs ? states[active.status]+" · "+dateText(active.savedAtMs) : "尚未保存");
}

function select(item, copy = false) {
  active = item && !copy ? item : {
    id:crypto.randomUUID().replaceAll("-",""),revision:0,title:item?.title || "",body:item?.body || "",
    url:item?.url || "", expiresAtMs:now()+7*86400000,status:"draft"
  };
  dirty = copy;
  const draft = active.status === "draft";
  setText("editor-title", draft ? (active.revision ? "编辑草稿" : "新建通知") : "通知详情");
  $("fields").disabled = !draft;
  ["title","body","url"].forEach(field => $(field).value = active[field]);
  $("expires").value = localInput(active.expiresAtMs);
  ["trial","save","publish"].forEach(id => $(id).hidden = !draft);
  $("clone").hidden = draft;
  $("withdraw").hidden = active.status !== "published";
  renderList(); preview(); showList(false);
  $("editor-title").focus({preventScroll:true});
}

function validForm() {
  if (!$("compose").reportValidity()) return false;
  if (!$("title").value.trim() || !$("body").value.trim()) {
    flash("标题和正文不可留空。",true);
    return false;
  }
  if (!Number.isFinite(deadline()) || deadline() <= now() || deadline() > now()+30*86400000) {
    flash("请设置未来 30 天内的到期时间。",true);
    $("expires").focus();
    return false;
  }
  return true;
}

async function save() {
  const result = await call("save",{
    ...target(active),title:$("title").value,body:$("body").value,url:$("url").value.trim(),expiresAtMs:deadline()
  });
  select(result.row);
  await load();
}

async function prepare(action) {
  if (action === "publish") await save();
  const proof = await call("prepare",{...target(active),action});
  confirmation = {action,...target(proof.row),confirmation:proof.confirmation};
  const publishing = action === "publish";
  setText("review-title",publishing ? "确认公开发布？" : "确认撤回通知？");
  setText("review-note",publishing ? "发布后，所有订阅用户均可查看。系统提醒可能延迟，请在两分钟内核对以下内容。"
    : "已展示的内容可能已被用户看到。客户端下次同步时移除该通知。");
  setText("review-headline",proof.row.title); setText("review-body",proof.row.body);
  setText("review-link",proof.row.url);
  setText("review-expiry","到期时间　"+dateText(proof.row.expiresAtMs)+"（北京）");
  setText("review-label",publishing ? "我已核对正文、链接、到期时间及接收范围" : "我了解撤回范围，并确认要移除此通知");
  $("ack").checked = false; $("commit").disabled = true;
  $("commit").className = publishing ? "primary" : "danger";
  setText("commit",publishing ? "确认发布" : "确认撤回");
  setText("review-error","");
  $("review").showModal();
}

$("ack").onchange = () => $("commit").disabled = !$("ack").checked || busy;
$("commit").onclick = () => perform(async () => {
  if (!confirmation || !$("ack").checked) return;
  const {action,...proof} = confirmation;
  const result = await call(action,{...proof,confirmed:true});
  $("review").close();
  select(result.row);
  await load();
  flash(action === "publish" ? "通知已发布" : "通知已撤回");
});
$("review").onclose = () => {confirmation = null; $("ack").checked = false;};
$("test").onclose = () => {setText("test-code","");setText("copy","复制测试码");};
document.querySelectorAll("dialog").forEach(dialog => {
  dialog.oncancel = e => { if (busy) e.preventDefault(); };
  dialog.querySelector(".close").onclick = () => dialog.close();
});
$("copy").onclick = async () => {
  try {
    await navigator.clipboard.writeText($("test-code").textContent);
    setText("copy","已复制");
  } catch {
    const range = document.createRange();
    range.selectNodeContents($("test-code"));
    const selected = window.getSelection();
    selected.removeAllRanges(); selected.addRange(range);
    setText("copy","请手动复制");
  }
};

$("login").onsubmit = e => {
  e.preventDefault();
  perform(async () => {
    const password = $("password").value;
    $("password").value = "";
    await call("login",{password});
    await load(); select(null);
  });
};
$("logout").onclick = () => {
  if (canLeave()) perform(async () => {
    await call("logout",{}); lock(); flash("已退出登录");
  });
};
$("compose").oninput = () => {dirty = true;preview();};
$("compose").onsubmit = e => {
  e.preventDefault();
  if (validForm()) perform(async () => {await save();flash("草稿已保存");});
};
$("trial").onclick = () => {
  if (!validForm()) return;
  perform(async () => {
    await save();
    const result = await call("test",target(active));
    setText("test-code",result.code);
    setText("test-expiry","仅本次样稿有效，"+dateText(result.expiresAtMs)+"（北京）失效。请勿公开分享。");
    $("test").showModal();
  });
};
$("publish").onclick = () => { if (validForm()) perform(() => prepare("publish")); };
$("withdraw").onclick = () => perform(() => prepare("withdraw"));
$("clone").onclick = () => select(active,true);
$("create").onclick = () => {if (canLeave()) select(null);};
$("toggle-history").onclick = () => showList(!$("workspace").classList.contains("show-records"));
$("refresh").onclick = () => {
  if (canLeave()) perform(async () => {
    await load(offset);select(rows.find(row => row.id === active?.id) || null);
  });
};
$("previous").onclick = () => perform(() => load(Math.max(0,offset-50)));
$("next").onclick = () => perform(() => load(offset+50));
$("search").oninput = renderList;
document.querySelectorAll("[data-filter]").forEach(button => {
  button.onclick = () => {
    filter = button.dataset.filter;
    document.querySelectorAll("[data-filter]").forEach(b => b.setAttribute("aria-pressed",String(button === b)));
    renderList();
  };
});
document.querySelectorAll("[data-days]").forEach(button => {
  button.onclick = () => {
    $("expires").value = localInput(now()+Number(button.dataset.days)*86400000);
    dirty = true; preview();
  };
});
desktop.onchange = () => showList(false);
window.addEventListener("beforeunload",e => {
  if (dirty) {e.preventDefault();e.returnValue = true;}
});
window.addEventListener("pageshow",e => {if (e.persisted) location.reload();});
perform(async () => {
  try {await load();select(null);}
  catch (err) {
    const existed = !$("access").hidden;
    lock();
    if (!existed) throw err;
  }
});
