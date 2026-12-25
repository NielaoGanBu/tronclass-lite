// Only installed in the isolated, same-origin course lookup window. No Android bridge.
(() => {
  'use strict';
  const base = '/jwglxt/xsxk/zzxkyzb_cx';
  // 学校页面展开教学班时用的是 zzxkyzbjk_ 前缀，其余查询是 zzxkyzb_。
  const detail = '/jwglxt/xsxk/zzxkyzbjk_cxJxbWithKchZzxkYzb.html';
  const entry = base + 'ZzxkYzbIndex.html';
  const pages = [entry, base + 'ZzxkYzbDisplay.html', base + 'ZzxkYzbChoosed.html'];
  const endpoints = [base + 'ZzxkYzbPartDisplay.html', detail, base + 'ZzxkYzbChoosedDisplay.html'];
  if (location.origin !== 'https://jwgl.usst.edu.cn' || !pages.includes(location.pathname) ||
      top.location.pathname !== entry || new URL(top.location.href).searchParams.get('gnmkdm') !== 'N253512') return;

  const state = top.__kbSelectionReads || (top.__kbSelectionReads = {records: []});
  const read = (name) => {
    const node = top.document.getElementById(name) || top.document.querySelector('input[name="' + name + '"]');
    if (!node || node.type === 'password') return '';
    return typeof node.value === 'string' ? node.value : '';
  };
  if (window === top) {
    window.__kbReadPage = () => {
      for (const key of ['xkxnm', 'xkxqm', 'iskxk', 'njdm_id', 'xh', 'zyh_id', 'xklc', 'xkkz_id']) state[key] = read(key);
      return state;
    };
  }
  const pick = row => {
    const result = {};
    for (const key of ['kch_id','jxb_id','kcmc','kch','jxbmc','jxbrl','yxzrs','sksj','jxdd','jsxx','xf','kklxdm',
        'jxbzls','kklxmc','kclbmc','kcxzmc','cxbj','xklc','xkkz_id','zyh_id','njdm_id','sfyxsksjct',
        'xxkbj','rwlx','rlkz','cdrlkz','rlzlkz','qz','jcxx_id']) {
      if (Object.prototype.hasOwnProperty.call(row, key)) result[key] = row[key];
    }
    return result;
  };
  // Never read request headers, cookies, login forms or non-query request bodies.
  const fields = params => {
    const obj = Object.create(null);
    for (const [key, value] of params) {
      if (!/^(?:[a-zA-Z][a-zA-Z0-9_]{0,39}|_)$/.test(key) || key in obj || value.length > 1024 ||
          /token|cookie|secret|password|passwd|session|ticket|auth|captcha|csrf|sign|nonce|yzm|action|save|delete|redirect|callback|method|operation|dotype/i.test(key)) return null;
      obj[key] = value;
    }
    return obj;
  };
  const originalOpen = XMLHttpRequest.prototype.open;
  const originalSend = XMLHttpRequest.prototype.send;
  const queries = new WeakMap();
  XMLHttpRequest.prototype.open = function(method, raw, ...args) {
    const url = new URL(raw, document.baseURI);
    const path = url.pathname;
    method = method.toUpperCase();
    queries.delete(this);
    if (state.error || url.origin !== location.origin || !['GET','POST'].includes(method) ||
        url.searchParams.getAll('gnmkdm').some(code => code !== 'N253512') ||
        (!pages.includes(path) && !endpoints.includes(path))) throw new Error('Read-only window');
    if (endpoints.includes(path) || path === pages[1]) queries.set(this, {method, path, query: fields(url.searchParams)});
    return originalOpen.call(this, method, raw, ...args);
  };
  XMLHttpRequest.prototype.send = function(body) {
    const info = queries.get(this);
    if (info) {
      const params = body == null || typeof body === 'string' ? new URLSearchParams(body || '') : null;
      // 仅记录表单需要防伪字段，令牌本身留在网页。原生请求重新读取当前页。
      const csrf = params && params.getAll('csrftoken').length === 1;
      if (csrf) params.delete('csrftoken');
      const form = params ? fields(params) : null;
      const category = (form && form.kklxdm) || read('kklxdm');
      this.addEventListener('loadend', () => {
        if (state.error) return;
        if (this.status === 429) { state.error = 'limit'; return; }
        if ([401,403,901].includes(this.status)) { state.error = 'login'; return; }
        if (this.status !== 200 || state.records.length >= 50) { state.error = 'data'; return; }
        try {
          const destination = new URL(this.responseURL);
          if (destination.origin !== location.origin || destination.pathname !== info.path) { state.error = 'login'; return; }
          const item = {path: info.path, method: info.method, category};
          if (form && info.query) { item.form = form; item.query = info.query; item.csrf = csrf ? '1' : '0'; }
          if (info.path === pages[1]) {
            // 分类页是 HTML。只保留本人刚用过的通识查询条件，不读取或保存响应正文。
            if (form && info.query && (form.kklxdm || info.query.kklxdm) === '10') state.records.push(item);
            return;
          }
          const data = this.responseType === 'json' ? this.response : JSON.parse(this.responseText);
          // 校方用 0 表示拒绝访问，用 flag 为 0 表示本次查询未通过，页面会自行提示原因。
          if (data === 0 || data === '0') { state.error = 'data'; return; }
          if (info.path === endpoints[0]) {
            if (data && String(data.flag) === '0') return;
            item.data = {tmpList: (data.tmpList || []).map(pick)};
            if (data.flag != null) item.data.flag = data.flag;
          } else item.data = (data || []).map(pick);
          state.records.push(item);
        } catch (_) { state.error = 'challenge'; }
      }, {once:true});
    }
    return originalSend.call(this, body);
  };
  document.addEventListener('submit', event => event.preventDefault(), true);
  document.addEventListener('click', event => {
    const action = event.target.closest('button,a,input[type=button],input[type=submit]');
    if (action && /^(选课|退选|退课|改选|换班)$/.test((action.textContent || action.value || '').trim())) {
      event.preventDefault(); event.stopImmediatePropagation();
    }
  }, true);
})();
