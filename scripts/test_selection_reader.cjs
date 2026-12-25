// No network or browser profile. Exercise the shipped document-start code against synthetic XHR.
const assert = require("node:assert/strict")
const fs = require("node:fs")
const path = require("node:path")
const vm = require("node:vm")
const code = fs.readFileSync(path.join(__dirname, "../schedule/src/main/assets/kb_selection_read.js"), "utf8")
const root = "https://jwgl.usst.edu.cn/jwglxt/xsxk/zzxkyzb_"
const index = root + "cxZzxkYzbIndex.html?gnmkdm=N253512&layout=default"
const detail = root.replace("zzxkyzb_", "zzxkyzbjk_") + "cxJxbWithKchZzxkYzb.html?gnmkdm=N253512"
const course = root + "cxZzxkYzbPartDisplay.html?gnmkdm=N253512"
const chosen = root + "cxZzxkYzbChoosedDisplay.html?gnmkdm=N253512"

function render(href = index) {
    class SyntheticXHR {
        open(method, url) { this.responseURL = url }
        addEventListener(event, cb) { assert.equal(event, "loadend"); this.done = cb }
        send() { this.sent = true }
    }
    const fields = { xkxnm: "2026", xkxqm: "12", iskxk: "1", xh: "sample-24", njdm_id: "2024", kklxdm: "01",
        zyh_id: "fake-major", xklc: "1", xkkz_id: "fake-batch" }
    const document = {
        baseURI: href,
        getElementById(id) {
            assert.ok(Object.hasOwn(fields, id), "non-business field accessed")
            return {value: fields[id]}
        },
        addEventListener() {},
        get cookie() { assert.fail("cookies must not be read") }
    }
    const ctx = { URL, URLSearchParams, location: new URL(href), document, XMLHttpRequest: SyntheticXHR }
    ctx.top = ctx.window = ctx
    vm.runInNewContext(code, ctx)
    ctx.complete = (url, data, body = "kch_id=C1&kklxdm=01", status = 200) => {
        const req = new ctx.XMLHttpRequest()
        req.open("POST", url)
        req.send(body)
        req.status = status
        req.responseText = JSON.stringify(data)
        req.done()
    }
    return ctx
}

for (const url of [index.replace("N253512","other"), index.replace(".cn/",".cn.example/"), root+"login.html"]) {
    assert.equal(render(url).__kbReadPage, undefined)
}
const ctx = render()
for (const url of [root + "saveClass.html", root + "removeClass.html", "https://example.invalid/test",
    detail + "/more", detail.replace(".html", ".html/more")]) {
    const req = new ctx.XMLHttpRequest()
    assert.throws(() => req.open("POST", url), /Read-only/)
    assert.equal(req.sent, undefined)
}
ctx.complete(course, { flag: "opaque", tmpList: [{ kch_id: "C1", kcmc: "测试课", private: "discard" }] })
ctx.complete(detail, [{jxb_id:"J1", jxbrl:"20", yxzrs:19, kch_id:"C1", other:"discard"}])
ctx.complete(chosen, [])
const state = ctx.__kbReadPage()
assert.equal(state.records.length, 3)
assert.equal(state.records[1].form.kch_id, "C1")
assert.equal(state.records[1].query.gnmkdm, "N253512")
assert.equal(state.records[1].data[0].yxzrs, 19)
assert.equal(state.xkxqm, "12")
assert.ok(!JSON.stringify(state).includes("discard"))
for (const body of ["token=discard","x=discard&x=discard","password=discard","auth=discard"]) {
    const page = render()
    page.complete(detail, [], body)
    assert.equal(page.__kbReadPage().records[0].form, undefined)
    assert.ok(!JSON.stringify(page.__kbReadPage()).includes("discard"))
}
for (const [status,reason] of [[429,"limit"],[901,"login"],[401,"login"],[500,"data"]]) {
    const page = render()
    page.complete(detail, [], "", status)
    assert.equal(page.__kbReadPage().error, reason)
    assert.throws(() => page.complete(detail, []), /Read-only/)
}
const plain = render()
plain.complete(course, { tmpList: [{ kch_id: "C1" }], sfxsjc: "0" })
plain.complete(course, { flag: "0", msg: "discard" })
plain.complete(chosen, null)
assert.deepEqual(JSON.parse(JSON.stringify(plain.__kbReadPage().records.map(r => r.data))), [{ tmpList: [{ kch_id: "C1" }] }, []])
plain.complete(course, 0)
assert.equal(plain.__kbReadPage().error, "data")
const challenge = render()
const redacted = render()
redacted.complete(detail, [{kch_id:'C1',jxb_id:'J1',jxbzls:1,do_jxb_id:'discard'}], 'kch_id=C1&csrftoken=discard')
assert.equal(redacted.__kbReadPage().records[0].csrf, '1')
assert.equal(redacted.__kbReadPage().records[0].data[0].jxbzls, 1)
assert.ok(!JSON.stringify(redacted.__kbReadPage()).includes('discard'))
redacted.complete(root + "cxZzxkYzbDisplay.html?gnmkdm=N253512", "discard", "kklxdm=10&csrftoken=discard")
assert.equal(redacted.__kbReadPage().records[1].form.kklxdm, '10')
assert.ok(!JSON.stringify(redacted.__kbReadPage()).includes('discard'))
assert.throws(() => redacted.complete(root.replace('zzxkyzb_', 'zzxkyzbjk_') + 'xkBcZyZzxkYzb.html', {}), /Read-only/)
challenge.complete(chosen, "verification required")
assert.equal(challenge.__kbReadPage().error, "challenge")
console.log("PASS selection reader: origin, path, read routes, field filtering, errors and no further calls")
