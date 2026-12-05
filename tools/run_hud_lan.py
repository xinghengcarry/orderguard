"""Two existing leased runtimes: integrated host + LAN guest, no new snapshot/world."""
from pathlib import Path
from types import SimpleNamespace
import argparse, json, shutil, socket, subprocess, time
import run_architecture_runtime as base
from run_hud_runtime import HudRunner


class LanRunner(HudRunner):
    def stage(self, scenario):
        super().stage(scenario)
        observer=base.CLIENT/'mods'/self.inputs['client_probe'].name
        base.require(observer.resolve().parent==(base.CLIENT/'mods').resolve(),'Unexpected observer path')
        observer.unlink()
        self.copy_input('client_probe',base.SERVER/'mods')
        # The former server is a client for this run; use existing client support mods.
        for source in (base.CLIENT/'mods').glob('*.jar'):
            target=base.SERVER/'mods'/source.name
            if not target.exists():shutil.copy2(source,target)
        (base.SERVER/'options.txt').write_text('fullscreen:false\nrenderDistance:4\nsimulationDistance:4\nmaxFps:40\nsoundCategory_master:0.0\n',encoding='utf-8')
        for name in ('architecture-client-events.jsonl','architecture-client-latest.json'):
            base.remove_managed(base.SERVER,name)

    def host_command(self):
        cmd=base.Runner.client_command(self,base.Scenario('normal',require_adopt=False))
        cmd=[v for v in cmd if not v.startswith('-Dorderguard.architecture.')]
        cmd[1:1]=['-Dogprobe.enabled=true','-Dogprobe.count=65','-Dogprobe.lanHost=true',
                  '-Dogprobe.output='+str(self.output/'host'),'-Dogprobe.lanPort='+self.server_props['server-port']]
        return cmd

    def guest_command(self, missing=False):
        cmd=base.Runner.client_command(self,base.Scenario('lan',client_candidate=True,
                    expected='rejected' if missing else 'connected',require_adopt=False,entries=1 if missing else 2))
        cmd=[v.replace(str(base.CLIENT),str(base.SERVER)).replace('requireContentAvailable=true','requireContentAvailable=false') for v in cmd]
        name_index=cmd.index('--username')+1;cmd[name_index]='OgLanGuest'
        cmd[1:1]=['-Dogprobe.lanGuest=true','-Dogprobe.enabled=true','-Dogprobe.count=65','-Dogprobe.reverse=true',
                  '-Dogprobe.output='+str(self.output/'guest'),'-Dogprobe.mode='+('missing_capability' if missing else 'normal')]
        return cmd

    def wait_json(self,path,process,timeout=240):
        deadline=time.monotonic()+timeout
        while True:
            if path.is_file():return base.read_json(path)
            base.require(process.poll() is None,'Runtime exited without '+path.name)
            base.require(time.monotonic()<deadline,'Timed out waiting for '+path.name)
            time.sleep(1)

    def run(self):
        self.stage(base.Scenario('lan',require_adopt=False))
        self.client_process=self.start(self.host_command(),base.CLIENT,'host')
        ready=self.wait_json(self.output/'host/lan-ready.json',self.client_process)
        base.require(ready['status']=='PASS','Integrated host failed')
        # The installed profile prefers IPv6; verify the explicitly requested IPv4 endpoint.
        with socket.create_connection(('127.0.0.1',int(self.server_props['server-port'])),timeout=5):pass
        if not self.args.missing_only:self.connected_guest()
        self.missing_guest()
        (self.output/'host/finish.request').touch()
        host=self.wait_json(self.output/'host/lan-host.json',self.client_process,90)
        base.require(host['status']=='PASS','LAN host: '+str(host))
        base.require(self.client_process.wait(timeout=45)==0,'Host nonzero exit');self.client_process=None

    def connected_guest(self):
        self.server_process=self.start(self.guest_command(),base.SERVER,'guest')
        latest=base.SERVER/'architecture-client-latest.json'
        deadline=time.monotonic()+240
        while True:
            if latest.is_file() and base.read_json(latest).get('event')=='result':break
            base.require(self.server_process.poll() is None,'LAN guest exited early')
            base.require(time.monotonic()<deadline,'LAN guest timeout')
            time.sleep(1)
        result=base.read_json(latest);base.write_json(self.output/'lan-guest.json',result)
        base.require(result['status']=='PASS','LAN guest: '+str(result.get('error')))
        base.require(self.server_process.wait(timeout=30)==0,'LAN guest nonzero exit');self.server_process=None
        base.require(base.read_json(self.output/'guest/client.json')['status']=='PASS','LAN HUD checks failed')

    def missing_guest(self):
        # Keep registries and all other channels identical; omit only the new HUD capability.
        latest=base.SERVER/'architecture-client-latest.json'
        for name in ('architecture-client-events.jsonl','architecture-client-latest.json'):
            base.remove_managed(base.SERVER,name)
        self.server_process=self.start(self.guest_command(missing=True),base.SERVER,'guest-missing')
        deadline=time.monotonic()+240
        while True:
            if latest.is_file() and base.read_json(latest).get('event')=='result':break
            base.require(self.server_process.poll() is None,'Missing-capability guest exited early')
            base.require(time.monotonic()<deadline,'Missing-capability guest timeout');time.sleep(1)
        rejected=base.read_json(latest);base.write_json(self.output/'lan-missing.json',rejected)
        base.require(rejected['status']=='PASS','Missing capability: '+str(rejected.get('error')))
        base.require(self.server_process.wait(timeout=30)==0,'Missing guest nonzero exit');self.server_process=None

    def cleanup(self):
        # Integrated host saves via Minecraft's own disconnect flow, not dedicated-server RCON.
        errors=[]
        if self.client_process and self.client_process.poll() is None:
            (self.output/'host').mkdir(exist_ok=True);(self.output/'host/finish.request').touch()
            try:self.client_process.wait(timeout=45)
            except subprocess.TimeoutExpired:
                self.client_process.terminate();self.client_process.wait(timeout=20)
                errors.append('Host needed termination; not a successful saved shutdown')
        if self.server_process and self.server_process.poll() is None:
            self.server_process.terminate();self.server_process.wait(timeout=20)
        self.collect('final-evidence')
        for stream in self.logs:stream.close()
        return {'processesStopped':all(p is None or p.poll() is not None for p in (self.client_process,self.server_process)),'errors':errors}


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output',type=Path,required=True)
    parser.add_argument('--execute',action='store_true')
    parser.add_argument('--missing-only',action='store_true')
    args=parser.parse_args();args.output=(base.PROJECT/args.output).resolve()
    base.require(args.output.is_relative_to(base.PROJECT/'compat-audit') and not args.output.exists(),'Fresh evidence directory required')
    inputs={'candidate':base.PROJECT/'build/libs/immortal-序衡.0.4.0.jar','core':base.GAME/'mods/immortal-公测V1.3-hotfix1.jar',
            'career':base.GAME/'mods/immortal-雷狱星枢0.1.1.jar','gecko':base.GAME/'mods/geckolib-forge-1.20.1-4.8.4.jar',
            'probe':base.PROJECT/'build/hud-lan-probe/orderguard-hud-probe.jar',
            'client_probe':base.PROJECT/'build/hud-lan-observer/orderguard-architecture-client.jar'}
    hashes={k:base.sha(p) for k,p in inputs.items()}
    for key in ('probe','client_probe'):
        prov=base.read_json(inputs[key].with_suffix('.provenance.json'))
        base.require(prov['candidate']['sha256']==hashes['candidate'] and prov['output']['sha256']==hashes[key],'Probe input mismatch')
    plan={'inputs':{k:{'path':str(p),'sha256':hashes[k]} for k,p in inputs.items()},'newSnapshots':0,
          'hostWorld':str(base.CLIENT/'saves/永生·零'),'guestRuntime':str(base.SERVER),'count':65,'sortingAndAdoptionDisabled':True,'missingCapabilityOnly':args.missing_only}
    print(json.dumps(plan,ensure_ascii=False),flush=True)
    if not args.execute:return
    args.count=65;args.corrupt=False;args.mode='normal'
    with base.pair_lock(3600):
        base.require(all(base.sha(p)==hashes[k] for k,p in inputs.items()),'Input changed during lease wait')
        args.output.mkdir(parents=True);base.write_json(args.output/'plan.json',plan)
        production=base.tree(base.GAME/'mods');backup=base.RuntimeBackup(args.output)
        runner=LanRunner(args,inputs,hashes,backup);error=None
        try:backup.prepare();runner.run()
        except BaseException as failure:error=type(failure).__name__+': '+str(failure)
        finally:
            cleanup=runner.cleanup();restored=backup.restore() if cleanup['processesStopped'] else {'status':'RECOVERY_REQUIRED'}
            unchanged=production==base.tree(base.GAME/'mods')
            result={'status':'PASS' if not error and not cleanup['errors'] and restored['status']=='RESTORED' and unchanged else 'FAIL',
                    'error':error,'cleanup':cleanup,'restoration':restored,'productionModsUnchanged':unchanged,'newSnapshots':0}
            base.write_json(args.output/'result.json',result);print(json.dumps(result,ensure_ascii=False),flush=True)
        return 0 if result['status']=='PASS' else 1

if __name__=='__main__':raise SystemExit(main())
