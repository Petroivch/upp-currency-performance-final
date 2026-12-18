from __future__ import annotations

from collections import Counter
from concurrent.futures import ThreadPoolExecutor
from datetime import date, timedelta
from pathlib import Path
import html
import json
import uuid
from urllib.request import Request
import re
import time
from urllib.error import HTTPError

import run


def request(port, path, status=200):
    try:
        return run.json_get(port,path)
    except HTTPError as exc:
        if exc.code!=status:
            raise
        return None


def trace_probe(port):
    trace_id=uuid.uuid4().hex
    parent_id=uuid.uuid4().hex[:16]
    r=Request(f"http://127.0.0.1:{port}/answer/2020-12-01/USD",headers={"traceparent":f"00-{trace_id}-{parent_id}-01"})
    with run.LOCAL_HTTP.open(r,timeout=10) as response:
        result=json.load(response)
    if result.get("date")!="2020-12-01" or result.get("code")!="USD":
        raise RuntimeError("trace scenario did not import the requested currency")
    trace=None
    time.sleep(7)
    for _ in range(12):
        try:
            trace=run.json_get(16686,"/api/v3/traces/"+trace_id)
            break
        except OSError:
            time.sleep(1)
    if trace is None:
        raise RuntimeError("Trace not returned from Jaeger")
    spans=[]
    def visit(node):
        if isinstance(node,dict):
            if "resourceSpans" in node:
                for resource in node["resourceSpans"]:
                    attrs=resource.get("resource",{}).get("attributes",[])
                    name=next((x.get("value",{}).get("stringValue","") for x in attrs if x.get("key")=="service.name"),"")
                    for scope in resource.get("scopeSpans",[]):
                        for s in scope.get("spans",[]):
                            spans.append({"service":name,"operation":s.get("name"),
                                "span_id":s.get("spanId"),"parent_id":s.get("parentSpanId"),
                                "start_ns":int(s.get("startTimeUnixNano",0)),
                                "end_ns":int(s.get("endTimeUnixNano",0))})
            else:
                for value in node.values():
                    visit(value)
        elif isinstance(node,list):
            for value in node:
                visit(value)
    visit(trace)
    if not spans:
        raise RuntimeError("No spans in Jaeger response")
    spans.sort(key=lambda s:s["start_ns"])
    lo=spans[0]["start_ns"]
    for span in spans:
        span["offset_ms"]=round((span.pop("start_ns")-lo)/1e6,3)
        span["end_ms"]=round((span.pop("end_ns")-lo)/1e6,3)
        span["duration_ms"]=round(span["end_ms"]-span["offset_ms"],3)
    run.save(run.OUTPUT/"jaeger-trace.json",{"trace_id":trace_id,
        "endpoint":"/api/v3/traces/"+trace_id,"spans":spans})
    top=86
    height=112+30*len(spans)
    parts=[f'<svg xmlns="http://www.w3.org/2000/svg" width="1000" height="{height}">',
           f'<rect width="1000" height="{height}" fill="#f3f6fa"/>',
           '<g font-family="Segoe UI, sans-serif" fill="#172333">',
           '<text x="30" y="34" font-size="24" font-weight="700">Distributed trace: Jaeger export</text>',
           f'<text x="30" y="55" font-size="13">Trace {trace_id} · elapsed milliseconds</text>']
    scale=500/max(x["end_ms"] for x in spans)
    for i,span in enumerate(spans):
        y=top+30*i
        owner=html.escape(span["service"])
        op=html.escape(span["operation"] or "")
        x=440+span["offset_ms"]*scale
        bar=max(2,span["duration_ms"]*scale)
        color="#17689e" if "parser" in span["service"] else "#bf5d28"
        parts.extend([f'<text x="30" y="{y+12}" font-size="13">{owner}: {op}</text>',
                      f'<rect x="{x:.2f}" y="{y}" width="{bar:.2f}" height="16" rx="3" fill="{color}"/>'])
    parts.append("</g></svg>")
    (run.OUTPUT/"jaeger-trace.svg").write_text("\n".join(parts)+"\n",encoding="utf-8")
    print("Jaeger",trace_id,[(x["service"],x["operation"],x["duration_ms"]) for x in spans],flush=True)


def instrument(java, work):
    fixture=run.app(java,work,"source",8082,seed=False,trace=True,fixture=True)
    target=run.app(java,work,"optimized",8081,trace=True,diagnostics=True)
    try:
        run.wait(8082,"/actuator/health",fixture)
        run.wait(8081,"/actuator/health",target)
        root=java.parent
        jcmd=root/"jcmd.exe"
        flight=work/"profile.jfr"
        heap=work/"heap.hprof"
        thread=work/"threads.txt"
        histogram=work/"histogram.txt"
        controller=target.pid
        run.java_command(jcmd,[controller,"JFR.start","name=upp","settings=profile"])
        began=time.monotonic()
        def work_one(i):
            d=(date(2020,1,1)+timedelta(days=i)).isoformat()
            row=request(8081,f"/answer/{d}/USD")
            if row["code"]!="USD" or row["date"]!=d:
                raise RuntimeError(f"Unexpected currency result for {d}")
        with ThreadPoolExecutor(4) as executor:
            tasks=[executor.submit(work_one,i) for i in range(90)]
            text=run.java_command(jcmd,[controller,"Thread.print","-l"])
            thread.write_text(text,encoding="utf-8")
            for f in tasks:
                f.result()
        request(8081,"/answer/1999-12-30/USD",status=404)
        request(8081,"/answer/1999-12-31/USD",status=404)
        dur=round(time.monotonic()-began,3)
        run.java_command(jcmd,[controller,"JFR.dump","name=upp","filename="+flight.relative_to(run.ROOT).as_posix()])
        run.java_command(jcmd,[controller,"JFR.stop","name=upp"])
        classes=run.java_command(jcmd,[controller,"GC.class_histogram"])
        histogram.write_text(classes,encoding="utf-8")
        run.java_command(jcmd,[controller,"GC.heap_dump",heap.relative_to(run.ROOT).as_posix()])
        raw=run.java_command(root/"jfr.exe",["print","--json","--events",
            "jdk.ExecutionSample,jdk.ObjectAllocationSample,jdk.GarbageCollection",flight])
        events=json.loads(raw)["recording"]["events"]
        cpu=Counter()
        allocations=Counter()
        gc=[]
        for event in events:
            values=event["values"]
            if event["type"]=="jdk.ExecutionSample":
                frames=(values.get("stackTrace") or {}).get("frames") or []
                if frames:
                    method=frames[0]["method"]
                    cpu[(method.get("type") or {}).get("name","")+"."+method.get("name","")]+=1
            if event["type"]=="jdk.ObjectAllocationSample":
                allocations[(values.get("objectClass") or {}).get("name","")]+=values.get("weight",0)
            if event["type"]=="jdk.GarbageCollection":
                gc.append({"name":values.get("name"),"cause":values.get("cause"),"duration": values.get("duration")})
        scrape=run.get(8081,"/actuator/prometheus").decode()
        counters=[line for line in scrape.splitlines() if not line.startswith("#") and re.match(
            r"^(currency_parse_attempts_total|currency_records_written_total|jvm_gc_pause_seconds_count)",line
        )]
        profile={
            "tool":"JDK 17 JFR and jcmd on optimized profile",
            "scope":"loopback fixture, separate diagnostic run, not timed JMeter rounds",
            "fresh_dates":90,"wall_seconds_with_thread_capture":dur,
            "thread_states":dict(Counter(re.findall(r"java\.lang\.Thread\.State: ([A-Z_]+)",text))),
            "top_cpu_sample_frames":cpu.most_common(12),
            "top_allocation_sample_weight_bytes":allocations.most_common(12),
            "gc_events":gc,
            "top_heap_classes":[line.strip() for line in classes.splitlines() if re.match(r"\s*\d+:\s+\d+\s+\d+",line)][:12],
            "dump_bytes":{"heap_hprof":heap.stat().st_size,"threads":thread.stat().st_size,"jfr":flight.stat().st_size},
            "actuator_counters":counters,
        }
        run.save(run.OUTPUT/"diagnostics.json",profile)
        print(json.dumps(profile,ensure_ascii=True),flush=True)
        trace_probe(8081)
    finally:
        run.stop(target)
        run.stop(fixture)


def main():
    work=run.TOOLS/"runs"/time.strftime("diagnostics-%Y%m%d-%H%M%S")
    work.mkdir(parents=True)
    instrument(run.java_home()/"bin"/"java.exe", work)


if __name__=="__main__":
    main()
