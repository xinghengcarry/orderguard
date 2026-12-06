"""Seal the successful HUD candidate, source and evidence without deploying it."""
from pathlib import Path
from datetime import datetime
from zoneinfo import ZoneInfo
import hashlib, json, shutil, zipfile

PROJECT=Path(__file__).resolve().parents[1]
GAME=PROJECT.parents[2]
OUT=GAME/'工作区/交付/序衡-0.4.0-Debuff扩容与排序-20261205'
EXPECTED='dcddadd97d3b90ca987b2ef2992ac5b9193382da5e704c5253ffd249e58ba814'

def sha(p):
    with p.open('rb') as stream:return hashlib.file_digest(stream,'sha256').hexdigest()
def read(p):return json.loads(p.read_text(encoding='utf-8-sig'))
def write(p,d):p.write_text(json.dumps(d,ensure_ascii=False,indent=2),encoding='utf-8')

def main():
    candidate=PROJECT/'build/libs/immortal-序衡.0.4.0.jar'
    assert sha(candidate)==EXPECTED,'Candidate changed after native acceptance'
    cases=['hud-closeout-timeout','hud-closeout-badack','hud-closeout-corrupt','hud-closeout-delayed']
    reports={}
    for name in cases:
        folder=PROJECT/'compat-audit'/name
        r=read(folder/'result.json');plan=read(folder/'plan.json')
        assert r['status']=='PASS' and r['restoration']['status']=='RESTORED' and r['productionModsUnchanged'] and r['newSnapshots']==0,name
        assert plan['inputs']['candidate']['sha256']==EXPECTED,name
        reports[name]={'status':'PASS','source':str(folder/'result.json'),'sha256':sha(folder/'result.json')}
    lan=PROJECT/'compat-audit/hud-closeout-lan-r3'
    aggregate=read(lan/'result.json')
    assert aggregate['error']=='RuntimeError: Missing capability: Rejection screen did not identify OrderGuard'
    assert aggregate['restoration']['status']=='RESTORED' and aggregate['productionModsUnchanged']
    assert read(lan/'plan.json')['inputs']['candidate']['sha256']==EXPECTED
    for name in ['lan-guest.json','host/lan-host.json','host/server.json','guest/client.json']:
        p=lan/name;assert read(p)['status']=='PASS',str(p)
        reports['LAN/'+name]={'status':'PASS','source':str(p),'sha256':sha(p)}
    guest=read(lan/'lan-guest.json');assert guest['entryCount']==2 and len(guest['disconnects'])==2
    cases.append('hud-closeout-lan-r3') # Preserve the failed aggregate alongside its passing subcase evidence.
    missing=PROJECT/'compat-audit/hud-closeout-lan-capability'
    result=read(missing/'result.json');observation=read(missing/'lan-missing.json')
    assert result['error']=='RuntimeError: Missing capability: Rejection screen did not identify OrderGuard'
    assert result['restoration']['status']=='RESTORED' and result['productionModsUnchanged']
    assert read(missing/'plan.json')['inputs']['candidate']['sha256']==EXPECTED
    assert observation['entryCount']==0 and observation['loginEvents']==[] and not (missing/'guest/client.json').exists()
    host_log=(missing/'host/client-launch.log').read_text('utf-8')
    guest_debug=missing/'final-evidence/server/logs/debug.log'
    host_debug=missing/'final-evidence/client/logs/debug.log'
    g=guest_debug.read_text('utf-8');h=host_debug.read_text('utf-8')
    assert 'for channel orderguard:debuff with index 0' in g
    assert 'Received empty payload on channel fml:handshake' in h
    assert '从客户端收到意外的自定义数据' in host_log and 'OgLanGuest[' not in host_log
    assert read(missing/'host/lan-host.json')['status']=='PASS'
    reports['LAN/missing-capability']={'status':'PASS_PROTECTION_WITH_GENERIC_FORGE_MESSAGE',
            'source':str(missing/'lan-missing.json'),'sha256':sha(missing/'lan-missing.json'),
            'scope':'Only HUD channel omitted, other mods and registries retained; no guest login/world entry; host saved and stopped',
            'observerFailure':'Named rejection UI assertion failed; original FAIL reports retained',
            'logs':{str(p):sha(p) for p in (guest_debug,host_debug)}}
    cases.append('hud-closeout-lan-capability')
    for name in ['hud-checks','hud-closeout-config','hud-closeout-login','hud-closeout-session']:
        p=PROJECT/'build'/name/'summary.json';r=read(p);assert r['status']=='PASS',name
        recorded=r.get('candidateSha256',r.get('releaseSha256'))
        if recorded:assert recorded==EXPECTED,name
        for entry in r.get('sourceInputs',[]):assert sha(Path(entry['path']))==entry['sha256'],entry['path']
        reports[name]={'status':'PASS','source':str(p),'sha256':sha(p)}
    # Source was compiled into the accepted candidate; tool/document changes do not require a new mod build.
    for p in (PROJECT/'src/main').rglob('*'):
        if p.is_file():assert p.stat().st_mtime_ns<=candidate.stat().st_mtime_ns,'Production source newer than build: '+str(p)
    OUT.mkdir(parents=True,exist_ok=True)
    shutil.copy2(candidate,OUT/candidate.name)
    evidence=OUT/'验收证据';evidence.mkdir(exist_ok=True)
    write(evidence/'LAN缺失能力-证据复核.json',reports['LAN/missing-capability'])
    excerpts={str(p):[line for line in p.read_text('utf-8').splitlines() if any(x in line for x in (
        'for channel orderguard:debuff with index 0','Received empty payload on channel fml:handshake',
        '从客户端收到意外的自定义数据','OgLanGuest['))] for p in (guest_debug,host_debug)}
    write(evidence/'LAN缺失能力-关键日志.json',excerpts)
    for name in cases:
        folder=PROJECT/'compat-audit'/name;dest=evidence/name;dest.mkdir(exist_ok=True)
        for p in folder.rglob('*'):
            rel=p.relative_to(folder)
            if not p.is_file() or any(s in rel.parts for s in ('original-runtime-files','final-evidence')):continue
            if p.suffix not in ('.json','.log','.txt','.png'):continue
            q=dest/rel;q.parent.mkdir(parents=True,exist_ok=True);shutil.copy2(p,q)
    for name in ['hud-checks','hud-closeout-config','hud-closeout-login','hud-closeout-session']:
        dest=evidence/name;dest.mkdir(exist_ok=True)
        for p in (PROJECT/'build'/name).rglob('*'):
            if p.is_file() and p.suffix in ('.json','.log'):
                q=dest/p.relative_to(PROJECT/'build'/name);q.parent.mkdir(parents=True,exist_ok=True);shutil.copy2(p,q)
    shutil.copy2(PROJECT/'build/hud-closeout-build.log',evidence/'完整构建.log')
    source=[]
    for root in ['src','tools','gradle']:
        source.extend(p for p in (PROJECT/root).rglob('*') if p.is_file() and '__pycache__' not in p.parts and p.suffix not in ('.class','.pyc'))
    for name in ['build.gradle','settings.gradle','gradle.properties','gradlew','gradlew.bat','README-序衡DLC.md']:
        p=PROJECT/name
        if p.is_file():source.append(p)
    source_manifest={p.relative_to(PROJECT).as_posix():sha(p) for p in sorted(set(source))}
    with zipfile.ZipFile(OUT/'源码与验证工具.zip','w',zipfile.ZIP_DEFLATED) as archive:
        for name in source_manifest:archive.write(PROJECT/name,name)
    write(OUT/'source-manifest.json',source_manifest)
    with zipfile.ZipFile(candidate) as archive:
        assert not any('validation/hud/' in n or 'HudLanProbe' in n or 'HudRuntimeProbe' in n for n in archive.namelist()),'Test helper leaked into release'
    prod=GAME/'mods/immortal-DLC管理.0.3.25.jar'
    assert sha(prod)=='dba08f434d97a96164264b920a9e2f8a0f0182772945fd9dccc35ba0ff797cfa'
    report={'status':'ACCEPTED_NOT_DEPLOYED','time':datetime.now(ZoneInfo('Asia/Shanghai')).isoformat(),
            'candidate':{'file':candidate.name,'bytes':candidate.stat().st_size,'sha256':EXPECTED},
            'productionOrderGuard':{'file':str(prod),'sha256':sha(prod)},'protocol':'oghud1','schemaVersion':2,
            'externalCareerUpdate':read(OUT/'收尾外部职业包更新.json'),
            'gates':reports,'newSnapshots':0,'formalWorldOpened':False,
            'testRuntimes':['validation-orderguard-0.3.22-client','validation-orderguard-0.3.22-dedicated'],
            'limits':['Native HUD fixtures: 256; native integrated/LAN: 65; offline boundary: 1024',
                      'LAN uses loopback sockets and offline test identities; no external account/WAN certification',
                      'Faulted startup emits a vanilla partial-start cleanup NPE; process exits and managed files are restored',
                      'Absent HUD channel is rejected by Forge before world entry; client shows generic Disconnected, not a named OrderGuard reason',
                      'No arbitrary third-party transformer compatibility or large-entity performance certification'],
            'artifacts':{p.relative_to(OUT).as_posix():sha(p) for p in OUT.rglob('*') if p.is_file() and p.name!='delivery-manifest.json'}}
    write(OUT/'delivery-manifest.json',report)
    print(json.dumps({'status':report['status'],'candidate':report['candidate'],'gates':len(reports),'output':str(OUT)},ensure_ascii=False))

if __name__=='__main__':main()
