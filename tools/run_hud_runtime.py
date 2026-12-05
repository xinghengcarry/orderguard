"""Use only the two existing locked runtimes; synthetic effects never enter production mods/worlds."""
from pathlib import Path
from types import SimpleNamespace
import argparse, json, shutil, time
import run_architecture_runtime as base

class HudRunner(base.Runner):
    def server_command(self):
        cmd=super().server_command()
        cmd[1:1]=['-Dogprobe.enabled=true',f'-Dogprobe.count={self.args.count}',
                   '-Dogprobe.output='+str(self.output/'server-probe'),
                   '-Dmixin.debug.export=true',f'-Dogprobe.corrupt={str(self.args.corrupt).lower()}',f'-Dogprobe.mode={self.args.mode}']
        return cmd
    def client_command(self,scenario):
        cmd=super().client_command(scenario)
        cmd=[value.replace('-Dorderguard.architecture.client.requireContentAvailable=true','-Dorderguard.architecture.client.requireContentAvailable=false') for value in cmd]
        cmd[1:1]=['-Dogprobe.enabled=true',f'-Dogprobe.count={self.args.count}',
                   '-Dogprobe.output='+str(self.output/'client-probe'),'-Dogprobe.reverse=true',f'-Dogprobe.mode={self.args.mode}']
        return cmd
    def stage(self,scenario):
        super().stage(scenario)
        self.copy_input('probe',base.CLIENT/'mods')
        for runtime in (base.SERVER,base.CLIENT):
            config=base.base_config()
            config.update(enabled=False,reorder=False,adoptHostLayout=False,sendLayoutOnLogin=False)
            base.write_json(runtime/'config/orderguard.json',config)
    def start_server(self,stage):
        self.server_process=self.start(self.server_command(),base.SERVER,stage)
        deadline=time.monotonic()+240
        path=self.output/'server-probe/server.json'
        while True:
            if self.args.corrupt and self.server_process.poll() is not None:
                text=(self.output/stage/'server-launch.log').read_text(encoding='utf-8',errors='replace')
                base.require('HUD 安全检查未通过' in text or 'Debuff ordinal/index damaged' in text,'Startup did not reject the damaged dictionary')
                base.require(not path.exists(),'Damaged dictionary reached ServerStartedEvent')
                self.server_process=None
                return
            base.require(self.server_process.poll() is None,'Server exited before HUD probe; inspect server-launch.log')
            if path.is_file():
                result=base.read_json(path);base.require(result['status']=='PASS','Server HUD probe: '+str(result))
                try:self.rcon('list');return
                except (OSError,EOFError):pass
            base.require(time.monotonic()<deadline,'Server HUD readiness timeout')
            time.sleep(1)

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output',type=Path,required=True)
    parser.add_argument('--count',type=int,default=256)
    parser.add_argument('--corrupt',action='store_true')
    parser.add_argument('--mode',choices=['normal','delayed','missing_ack','bad_ack'],default='normal')
    parser.add_argument('--execute',action='store_true')
    args=parser.parse_args()
    args.output=(base.PROJECT/args.output).resolve()
    base.require(args.output.is_relative_to(base.PROJECT/'compat-audit') and not args.output.exists(),'Use a fresh project compat-audit artifact directory')
    for runtime in (base.SERVER,base.CLIENT):base.require(runtime.is_dir(),'Existing snapshot required')
    inputs={'candidate':base.PROJECT/'build/libs/immortal-序衡.0.4.0.jar',
            'core':base.GAME/'mods/immortal-公测V1.3-hotfix1.jar',
            'career':base.GAME/'mods/immortal-雷狱星枢0.1.1.jar',
            'gecko':base.GAME/'mods/geckolib-forge-1.20.1-4.8.4.jar',
            'probe':base.PROJECT/'build/hud-probe/orderguard-hud-probe.jar',
            'client_probe':base.PROJECT/'build/hud-observer/orderguard-architecture-client.jar'}
    hashes={k:base.sha(p) for k,p in inputs.items()}
    for key in ('probe','client_probe'):
        prov=base.read_json(inputs[key].with_suffix('.provenance.json'))
        base.require(prov['candidate']['sha256']==hashes['candidate'] and prov['output']['sha256']==hashes[key], 'Rebuild probe for current candidate')
    plan={'inputs':{k:{'path':str(p),'sha256':hashes[k]} for k,p in inputs.items()},'count':args.count,
          'newSnapshots':0,'server':str(base.SERVER),'client':str(base.CLIENT),'corrupt':args.corrupt,'mode':args.mode,'sortingAndAdoptionDisabled':True}
    print(json.dumps(plan,ensure_ascii=False),flush=True)
    if not args.execute:return
    args.client_timeout=300;args.start_timeout=240
    with base.pair_lock(3600):
        base.require(all(base.sha(p)==hashes[k] for k,p in inputs.items()),'Input changed waiting for lease')
        args.output.mkdir(parents=True)
        base.write_json(args.output/'plan.json',plan)
        production=base.tree(base.GAME/'mods');backup=base.RuntimeBackup(args.output)
        runner=HudRunner(args,inputs,hashes,backup);error=None;cleanup={}
        try:
            backup.prepare();scenario=base.Scenario('hud',expected='rejected' if args.mode in ('missing_ack','bad_ack') else 'connected',require_adopt=False,entries=2 if args.mode=='delayed' else 1)
            runner.stage(scenario);runner.start_server('hud')
            if not args.corrupt:
                result=runner.wait_client(scenario,'hud');base.write_json(args.output/'client-observer.json',result)
                if scenario.expected=='connected':
                    client=base.read_json(args.output/'client-probe/client.json');base.require(client['status']=='PASS','Client HUD assertions failed')
                else:
                    base.require(not (args.output/'client-probe/client.json').exists(),'Rejected connection entered the world')
        except BaseException as failure:error=type(failure).__name__+': '+str(failure)
        finally:
            cleanup=runner.cleanup()
            restored=backup.restore() if cleanup.get('processesStopped') else {'status':'RECOVERY_REQUIRED'}
            unchanged=production==base.tree(base.GAME/'mods')
            report={'status':'PASS' if not error and restored['status']=='RESTORED' and unchanged and not cleanup.get('errors') else 'FAIL',
                    'error':error,'cleanup':cleanup,'restoration':restored,'productionModsUnchanged':unchanged,'newSnapshots':0}
            base.write_json(args.output/'result.json',report);print(json.dumps(report,ensure_ascii=False),flush=True)
        return 0 if report['status']=='PASS' else 1
if __name__=='__main__':raise SystemExit(main())
