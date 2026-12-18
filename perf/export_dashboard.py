from __future__ import annotations

from datetime import datetime
import html
import json
import math
from urllib.parse import urlencode

import run


def fetch(expr, lo, hi):
    path="/api/v1/query_range?"+urlencode({"query":expr,"start":lo,"end":hi,"step":2})
    try:
        payload=run.json_get(3000,"/api/datasources/proxy/uid/upp-prometheus"+path,20)
        source="Grafana provisioned datasource / Prometheus"
    except OSError:
        payload=run.json_get(9090,path,20)
        source="Prometheus query_range using Grafana provisioned dashboard expression"
    if payload.get("status")!="success":
        raise RuntimeError(payload)
    series=[]
    for item in payload["data"]["result"]:
        points=[(ts,float(value)) for ts,value in item["values"] if math.isfinite(float(value))]
        if points:
            series.append({"labels":item["metric"],"points":points})
    return {"source":source,"query":expr,"series":series}


def svg(charts,path,lo,hi):
    width=1120
    panel_height=230
    page_height=76+panel_height*len(charts)+20
    parts=[f'<svg xmlns="http://www.w3.org/2000/svg" width="{width}" height="{page_height}" viewBox="0 0 {width} {page_height}">',
           f'<rect width="{width}" height="{page_height}" fill="#f3f6fa"/>',
           '<g font-family="Segoe UI, sans-serif">',
           '<text x="34" y="34" fill="#172333" font-size="24" font-weight="700">Currency parser: Grafana dashboard series</text>',
           '<text x="34" y="57" fill="#566876" font-size="13">Rendered export of the dashboard queries, 2 s sampling. Time stamps UTC.</text>']
    colors={"baseline":"#bf5d28","optimized":"#17689e"}
    for i,chart in enumerate(charts):
        y=76+i*panel_height
        left,right,top,bottom=100,1070,y+56,y+192
        parts.extend([f'<rect x="34" y="{y}" rx="7" width="1040" height="218" fill="white"/>',
                      f'<text x="52" y="{y+28}" fill="#172333" font-weight="700" font-size="18">{html.escape(chart["title"])}</text>'])
        allpts=[v for serie in chart["series"] for _,v in serie["points"]]
        peak=max(allpts,default=1) or 1
        for frac in [0,.25,.5,.75,1]:
            gy=bottom-frac*(bottom-top)
            value=peak*frac
            parts.extend([f'<line x1="{left}" y1="{gy:.1f}" x2="{right}" y2="{gy:.1f}" stroke="#e1e8f0"/>',
                          f'<text x="{left-9}" y="{gy+4:.1f}" text-anchor="end" fill="#566876" font-size="11">{value:.3g}</text>'])
        for idx,serie in enumerate(chart["series"]):
            variant=serie["labels"].get("variant","")
            color=colors.get(variant,"#657483")
            parts.append(f'<text x="{750+idx*110}" y="{y+27}" fill="{color}" font-size="12">{html.escape(variant)}</text>')
            chunks=[[]]
            for t,v in serie["points"]:
                if chunks[-1] and t-chunks[-1][-1][0]>3:
                    chunks.append([])
                chunks[-1].append((t,v))
            for chunk in chunks:
                points=' '.join(f"{left+(t-lo)/(hi-lo)*(right-left):.1f},{bottom-(v/peak)*(bottom-top):.1f}" for t,v in chunk)
                if len(chunk)>1:
                    parts.append(f'<polyline points="{points}" fill="none" stroke="{color}" stroke-width="2"/>')
                elif chunk:
                    x,gy=points.split(",")
                    parts.append(f'<circle cx="{x}" cy="{gy}" r="2" fill="{color}"/>')
        for f in [0,.25,.5,.75,1]:
            xt=left+f*(right-left)
            stamp=datetime.utcfromtimestamp(lo+f*(hi-lo)).strftime("%H:%M:%S")
            parts.append(f'<text x="{xt:.1f}" y="{bottom+16}" text-anchor="middle" fill="#566876" font-size="11">{stamp}</text>')
    parts.append("</g></svg>")
    path.write_text("\n".join(parts)+"\n",encoding="utf-8")


def main():
    report=json.loads((run.OUTPUT/"jmeter.json").read_text(encoding="utf-8"))
    lo=min(x["first_unix_ms"] for x in report["runs"])//1000-8
    hi=max(x["last_unix_ms"] for x in report["runs"])//1000+6
    board=json.loads((run.ROOT/"observability/grafana/dashboard.json").read_text(encoding="utf-8"))
    payload=[]
    selected={"HTTP throughput","HTTP p95","Heap used","GC pauses","Process CPU"}
    for panel in board["panels"]:
        if panel["title"] in selected:
            payload.append({"title":panel["title"],**fetch(panel["targets"][0]["expr"],lo,hi)})
    run.save(run.OUTPUT/"grafana-series.json",{"dashboard":board["uid"],"from_unix":lo,"to_unix":hi,"panels":payload})
    charts=[x for x in payload if x["series"]]
    if not charts:
        raise RuntimeError("Prometheus has no finite samples for the JMeter interval")
    svg(charts,run.OUTPUT/"grafana-series.svg",lo,hi)
    print([(x["title"],x["source"],sum(len(y["points"]) for y in x["series"])) for x in payload])


if __name__=="__main__":
    main()
