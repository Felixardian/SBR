#!/usr/bin/env python3
"""Capture the same scroll sequence, UI and service memory, without collecting frame contents."""
import argparse
import csv
import json
import pathlib
import re
import statistics
import subprocess
import time

def adb(*args):
    return subprocess.check_output(["adb","shell",*map(str,args)],text=True,timeout=60)
def memory(proc):
    raw=adb("dumpsys","meminfo",proc)
    def part(pattern):
        m=re.search(pattern,raw,re.M)
        return int(m[1]) if m else None
    total=part(r"TOTAL PSS:\s*(\d+)")
    if total is None: total=part(r"^\s*TOTAL\s+(\d+)")
    graphics=part(r"^\s*Graphics:\s*(\d+)")
    return {"pss_kb":total,"graphics_kb":graphics,
            "non_graphics_kb": total-graphics if None not in (total,graphics) else None,
            "rss_kb":part(r"TOTAL RSS:\s*(\d+)"),"swap_kb":part(r"TOTAL SWAP PSS:\s*(\d+)")}
def percentile(data,p):
    return sorted(data)[min(len(data)-1,int(p*(len(data)-1)+.5))] if data else None
def frames(raw):
    header=[]
    samples=[]
    for s in raw.splitlines():
        if s.startswith("Flags,"): header=s.split(",")
        elif header and re.match(r"^\d+,",s):
            row=dict(zip(header,s.split(",")))
            if row.get("Flags")!="0": continue
            try:
                dur=(int(row["FrameCompleted"])-int(row["IntendedVsync"]))/1e6
                if 0<dur<10000: samples.append(round(dur,3))
            except (ValueError,KeyError): pass
    return samples

def summary(raw):
    def number(key):
        m=re.search(key+r":\s*(\d+)",raw)
        return int(m[1]) if m else None
    n=number("Total frames rendered")
    slow=number("Janky frames")
    durations=frames(raw)
    return {"hwui_count":n,"janky":slow,"jank_pct":round(100*slow/n,2) if n and slow is not None else None,
            "recent_n":len(durations),"recent_p50_ms":percentile(durations,.50),
            "recent_p95_ms":percentile(durations,.95),"recent_p99_ms":percentile(durations,.99)}
def main():
    ap=argparse.ArgumentParser()
    ap.add_argument("client",choices=["native","flutter"])
    ap.add_argument("--runs",type=int,default=5)
    ap.add_argument("--cycles",type=int,default=6)
    ap.add_argument("--tag",default="off")
    ap.add_argument("--out",type=pathlib.Path,default=pathlib.Path("results"))
    args=ap.parse_args()
    package="com.sbr.box."+("native" if args.client=="native" else "rusttest")
    if args.runs < 1 or args.cycles < 1 or not re.fullmatch(r"[A-Za-z0-9_.-]+",args.tag):
        ap.error("使用正整数轮次及文件名安全的场景代号")
    if package not in next((s for s in adb("dumpsys","window").splitlines() if "mCurrentFocus=" in s),""):
        raise SystemExit("请在同一设备上打开待测首页。")
    dims=re.findall(r"(\d+)x(\d+)",adb("wm","size"))[-1]
    width,height=map(int,dims)
    args.out.mkdir(parents=True,exist_ok=True)
    def scroll():
        for a,b in [(.76,.27),(.27,.76)]:
            adb("input","swipe",width//2,int(height*a),width//2,int(height*b),380)
            time.sleep(.35)
    for _ in range(2): scroll()
    sessions=[]
    for run in range(args.runs):
        adb("dumpsys","gfxinfo",package,"reset")
        for _ in range(args.cycles): scroll()
        raw=adb("dumpsys","gfxinfo",package,"framestats")
        ui=memory(package)
        core=memory(package+":core") if adb("sh","-c",'"pidof '+package+':core || true"').strip() else {}
        record={"client":args.client,"tag":args.tag,"run":run+1,**summary(raw),**ui,
                "core_pss_kb":core.get("pss_kb")}
        sessions.append(record)
        print(json.dumps(record,ensure_ascii=False))
    with (args.out/(args.client+"-"+args.tag+".csv")).open("w",encoding="utf-8",newline="") as f:
        writer=csv.DictWriter(f,fieldnames=sessions[0].keys())
        writer.writeheader()
        writer.writerows(sessions)
    for field in ("jank_pct","recent_p95_ms","pss_kb","non_graphics_kb","core_pss_kb"):
        values=[s[field] for s in sessions if s[field] is not None]
        if values: print(field,statistics.median(values))
if __name__=="__main__": main()
