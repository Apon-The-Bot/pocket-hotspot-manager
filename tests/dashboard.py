"""Local browser UI contract only. No device connection or live network rules."""
import json
import os
import sys
from pathlib import Path
from playwright.sync_api import sync_playwright

base = Path(__file__).resolve().parents[1] / "frontend"
sample = {"online":True,"mac": "02:00:00:00:00:01", "live": {
    "hostname": "Study-Tablet", "ip": "192.0.2.42", "state": "REACHABLE", "since": 1700000000000}}
state = dict(devices=[{"online":False,"systemBlocked":True,"name":"Old phone","mac":"02:00:00:00:00:02"},sample], events=[[1700000000000,"Error · priority in use"],[1700000001000,"Verified · 3 managed"]], days=[], profiles=[], ap="test0", count=1,
             engine="Idle", gap="Earlier counter interruption", error="", status="Hotspot on", enabled=True, restart=False)
sent = []


def handle(route):
    request = route.request
    path = request.url.partition("http://127.0.0.1:8876")[2]
    if path.startswith("/api/"):
        assert request.headers["authorization"] == "Bearer fixture"
        if request.method == "POST":
            assert request.headers["origin"] == "http://127.0.0.1:8876"
            sent.append(request.post_data_json)
            if sent[-1]["action"]=="refresh":
                state["scan"]=state.get("scan",0)+1
        route.fulfill(status=200, content_type="application/json", body=json.dumps(state))
    elif path in ("/", "/main.css", "/main.js"):
        route.fulfill(path=base / ("index.html" if path == "/" else "dist" + path))
    else:
        route.abort()


def screenshots(browser):
    """Capture the bundled UI with documentation-only sample records."""
    out=base.parent/"docs"/"images"
    out.mkdir(parents=True,exist_ok=True)
    clients=[
        dict(mac="02:00:00:00:01:01",online=True,managed=True,name="Study tablet",
             live=dict(ip="192.0.2.18",since=1735732800000),down=2000,up=1000,quota=500000000,total=True,
             rx=236000000,tx=18000000,dr=196000,ur=46000),
        dict(mac="02:00:00:00:01:02",online=True,managed=True,name="Guest laptop",
             live=dict(ip="192.0.2.25",since=1735736400000),down=5000,up=2000,rx=47000000,tx=3000000,dr=362000,ur=12000),
        dict(mac="02:00:00:00:01:03",online=False,systemBlocked=True,name="Old phone")]
    saved=state.copy()
    state.update(devices=clients, count=2, engine="Active · 2 managed",ap="wlan2")
    page=browser.new_page(viewport={"width":390,"height":844},device_scale_factor=2,timezone_id="UTC")
    page.route("**/*",handle)
    page.goto("http://127.0.0.1:8876/#fixture")
    page.get_by_text("Study tablet",exact=True).wait_for()
    page.screenshot(animations="disabled",path=out/"overview.png")
    page.get_by_role("button",name="Devices",exact=True).click()
    page.screenshot(animations="disabled",path=out/"devices.png")
    page.get_by_text("Study tablet",exact=True).click()
    page.get_by_role("dialog").wait_for()
    page.screenshot(animations="disabled",path=out/"limits.png")
    page.close()
    state.update(saved)

with sync_playwright() as pw:
    browser = pw.chromium.launch()
    if "--screenshots" in sys.argv:
        screenshots(browser)
    for width, mode in [(360, "light"), (412, "dark")]:
        page = browser.new_page(viewport={"width": width, "height": 780}, color_scheme=mode)
        page.set_default_timeout(4000)
        page.route("**/*", handle)
        page.goto("http://127.0.0.1:8876/#fixture")
        page.get_by_text("192.0.2.42").wait_for()
        assert page.locator(".tile .online,.tile .offline").all_text_contents()==["Online","Offline"]
        alert=page.get_by_role("alert")
        shortcut=page.get_by_role("button",name="View logs",exact=True)
        assert alert.count()==0 and shortcut.count()==0
        state.update(error="priority in use",engine="Waiting to retry")
        alert.wait_for()
        assert "priority in use" in alert.inner_text() and state["gap"] not in alert.inner_text()
        shortcut.click()
        page.get_by_role("heading",name="Diagnostics").wait_for()
        assert shortcut.count()==0
        page.get_by_role("button",name="Overview",exact=True).click()
        state.update(error="",engine="Active")
        alert.wait_for(state="detached")
        assert shortcut.count()==0
        page.get_by_role("button",name="Logs",exact=True).click()
        page.get_by_text("Earlier usage gap",exact=False).wait_for()
        page.get_by_role("button",name="Overview",exact=True).click()
        sample.update(managed=True,down=256,up=128,dr=32000,ur=16000,offeredDown=150000,offeredUp=24000)
        page.get_by_role("button",name="Devices",exact=True).click()
        page.get_by_text("Before limit",exact=True).wait_for()
        grid=page.locator(".rate-grid")
        assert grid.locator("strong").all_text_contents()==["Passed","256 Kbps","128 Kbps"]
        assert "1.20 Mbps" in grid.inner_text()
        assert page.evaluate("document.body.scrollWidth <= innerWidth")
        page.get_by_text("Study-Tablet",exact=True).click()
        assert page.locator("nav").evaluate("el=>!!el.closest('[inert]')")
        assert page.get_by_label("Device name").get_attribute("placeholder")=="Study-Tablet"
        page.get_by_text("Normal", exact=True).click()
        page.get_by_text("500 MB", exact=True).click()
        page.get_by_label("Device name").fill("Study phone")
        assert page.evaluate("document.body.scrollWidth <= innerWidth")
        page.get_by_text("Save settings").click()
        page.get_by_role("dialog").wait_for(state="hidden")
        assert not page.locator("nav").evaluate("el=>!!el.closest('[inert]')")
        assert sent[-1]["down"] == 2000 and sent[-1]["up"] == 1000
        assert sent[-1]["mb"] == 500 and sent[-1]["managed"] and sent[-1]["total"]
        page.get_by_role("button",name="Logs",exact=True).click()
        page.get_by_text("Verified · 3 managed",exact=True).wait_for()
        page.get_by_text("Problems",exact=True).click()
        assert page.locator(".log").count()==1 and "priority in use" in page.locator(".log").inner_text()
        for tab in ["Devices", "Usage", "Settings", "Overview"]:
            page.get_by_role("button", name=tab, exact=True).click()
            page.get_by_role("heading", name=tab, exact=True).wait_for()
            assert page.evaluate("document.body.scrollWidth <= innerWidth")
        sample["name"]="Desk alias"
        page.goto("about:blank")
        page.goto("http://127.0.0.1:8876/#fixture")
        page.get_by_text("Desk alias",exact=True).wait_for()
        page.get_by_role("button", name="Devices", exact=True).click()
        for label,expected in [("Online","Desk alias"),("Offline","Old phone"),("Blocked","Old phone")]:
            page.get_by_role("button",name=label,exact=True).click()
            assert page.locator(".tile b").all_text_contents()==[expected]
        page.get_by_role("button",name="All",exact=True).click()
        page.get_by_text("Blocked by Android",exact=True).wait_for()
        def swipe(offset, start, end):
            return page.evaluate("""([offset,start,end]) => {
              const main=document.querySelector("main")
              main.style.minHeight="200vh"
              window.scrollTo(0,offset)
              const point=y=>new Touch({identifier:1,target:main,clientX:90,clientY:y})
              main.dispatchEvent(new TouchEvent("touchstart",{bubbles:true,touches:[point(start)]}))
              main.dispatchEvent(new TouchEvent("touchmove",{bubbles:true,touches:[point(end)]}))
              const pull=document.querySelector(".pull")
              const expected=offset===0?Math.max(0,Math.min(1,(end-start)/80)):0
              if(Number(getComputedStyle(pull).getPropertyValue("--pull"))!==expected)throw Error("pull progress")
              main.dispatchEvent(new TouchEvent("touchend",{bubbles:true,changedTouches:[point(end)]}))
              return window.scrollY
            }""",[offset,start,end])
        before=len(sent)
        swipe(0,400,150)
        swipe(0,150,190)
        assert swipe(120,150,400)>1
        assert swipe(120,400,150)>1
        page.evaluate("() => new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(()=>resolve(true))))")
        assert len(sent)==before
        assert not page.get_by_text("Refreshing…",exact=True).count()
        swipe(0,150,400)
        page.locator(".pull.spinning").wait_for()
        page.get_by_text("Updated",exact=True).wait_for()
        assert not page.locator(".pull.spinning").count()
        page.locator(".pull.success path").wait_for()
        page.locator(".pull.idle").wait_for(state="attached")
        page.wait_for_function("getComputedStyle(document.querySelector('.pull')).opacity==='0'")
        assert sent[before:]==[{"action":"refresh"}]
        page.locator("main").evaluate("el=>el.style.minHeight=''")
        search=page.get_by_placeholder("Find name, MAC or IP")
        search.fill("no-match")
        page.get_by_text("No matching addresses.").wait_for()
        search.fill("study-tablet")
        page.get_by_text("Desk alias",exact=True).wait_for()
        del sample["name"]
        del sample["live"]["hostname"]
        page.goto("about:blank")
        page.goto("http://127.0.0.1:8876/#fixture")
        page.get_by_text("Device · 00:00:01",exact=True).wait_for()
        sample["live"]["hostname"]="Study-Tablet"
        for key in ["managed","down","up","dr","ur","offeredDown","offeredUp"]:
            sample.pop(key)
        page.close()
    # Exercise the private Android message port without a real vibrator or hotspot.
    page=browser.new_page(viewport={"width":375,"height":800})
    page.set_default_timeout(4000)
    def asset(route):
        name=route.request.url.rsplit("/",1)[-1]
        if name not in ("index.html","main.js","main.css"):
            return route.abort()
        route.fulfill(path=base/name if name=="index.html" else base/"dist"/name)
    page.route("**/*",asset)
    page.goto("https://appassets.androidplatform.net/index.html")
    page.evaluate("""state=>{
      const ch=new MessageChannel()
      window.pulses=[]
      ch.port1.onmessage=e=>{
        if(e.data.startsWith("pulse:")){pulses.push(e.data);return}
        const {id,body}=JSON.parse(e.data)
        if(body?.action==="vibration")state.vibration=body.enabled
        ch.port1.postMessage(JSON.stringify({id,value:state}))
      }
      window.postMessage("pocket","*",[ch.port2])
    }""",dict(state,reduceMotion=True,vibration=True,days=[["2026-01-01",3000,1000]]))
    page.get_by_role("button",name="Usage",exact=True).click()
    assert page.locator(".traffic span").first.evaluate("el=>el.style.width")=="75%"
    assert page.evaluate("getComputedStyle(document.querySelector('.screen')).animationName==='none'")
    page.get_by_role("button",name="Settings",exact=True).click()
    page.get_by_text("Test vibration").click()
    page.wait_for_function("pulses.includes('pulse:confirm')")
    page.get_by_label("Haptics & vibration").click()
    page.wait_for_function("Array.from(document.querySelectorAll('button')).some(b=>b.innerText=='Test vibration'&&b.disabled)")
    page.close()
    browser.close()
    print("Dashboard form, tabs, auth header and narrow layout checks passed")
