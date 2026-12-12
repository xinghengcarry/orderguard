"""Execute actual ClientHint against explicit rendering/event/state boundary ports."""
from pathlib import Path
import argparse
import hashlib
import json
import subprocess
import os
import sys

from core_input import PROJECT, sha256_file
from login_client_ports import client_ports


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--java-home', type=Path, default=Path('D:/java17'))
    parser.add_argument('--client-source', type=Path, default=PROJECT/'src/main/java/com/immortaladdon/orderguard/client/ClientHint.java')
    parser.add_argument('--release-fixture', type=Path, help='Execute a release ClientHint class with official or SRG Minecraft names')
    parser.add_argument('--output-dir', type=Path, default=PROJECT/'build/client-restore-checks')
    parser.add_argument('--summary', type=Path)
    args = parser.parse_args()
    out = args.output_dir.resolve(); out.mkdir(parents=True, exist_ok=True)
    summary_path = (args.summary or out/'summary.json').resolve()
    result = {'status': 'FAIL', 'scope': 'ACTUAL_CLIENT_HINT_WITH_RENDERING_EVENT_AND_STATE_BOUNDARY_PORTS', 'groups': [],
              'executionMode': 'RELEASE_FIXTURE' if args.release_fixture else 'PRODUCTION_SOURCE',
              'limitations': ['No game rendering or real network event dispatch; actual Forge lifecycle event coverage is in run_login_session_checks.py']}
    try:
        sources = client_ports()
        sources.update({
            'net/minecraft/network/Connection.java': '''package net.minecraft.network;
public final class Connection { public boolean connected; public Connection(boolean connected){this.connected=connected;} public boolean isConnected(){return connected;} }''',
            'net/minecraft/network/chat/Component.java': 'package net.minecraft.network.chat; public interface Component { public static MutableComponent literal(String text) { return new MutableComponent(text); } }',
            'net/minecraft/network/chat/MutableComponent.java': 'package net.minecraft.network.chat; public record MutableComponent(String text) implements Component {}',
            'net/minecraftforge/api/distmarker/Dist.java': 'package net.minecraftforge.api.distmarker; public enum Dist {CLIENT,DEDICATED_SERVER}',
            'net/minecraftforge/eventbus/api/SubscribeEvent.java': 'package net.minecraftforge.eventbus.api; public @interface SubscribeEvent {}',
            'net/minecraftforge/fml/common/Mod.java': 'package net.minecraftforge.fml.common; public @interface Mod { public @interface EventBusSubscriber { String modid(); net.minecraftforge.api.distmarker.Dist value(); } }',
            'net/minecraftforge/client/event/ClientPlayerNetworkEvent.java': '''package net.minecraftforge.client.event;
public class ClientPlayerNetworkEvent { public static class LoggingIn {} public static class LoggingOut {
 private final net.minecraft.network.Connection connection; public LoggingOut(net.minecraft.network.Connection connection){this.connection=connection;}
 public net.minecraft.network.Connection getConnection(){return connection;} } }''',
            'net/minecraftforge/client/event/ScreenEvent.java': '''package net.minecraftforge.client.event;
public class ScreenEvent { public static class Init { public record Post(net.minecraft.client.gui.screens.Screen screen) { public net.minecraft.client.gui.screens.Screen getScreen(){return screen;} } } }''',
            'net/minecraftforge/event/TickEvent.java': 'package net.minecraftforge.event; public class TickEvent { public enum Phase {START,END} public static class ClientTickEvent { public Phase phase=Phase.END; } }',
            'com/immortaladdon/orderguard/LayoutState.java': '''package com.immortaladdon.orderguard;
public final class LayoutState { public record Token(long operationId,long layoutGeneration){} public Token token(){return new Token(OrderGuard.op,OrderGuard.gen);} }''',
            'com/immortaladdon/orderguard/OrderGuard.java': '''package com.immortaladdon.orderguard;
public final class OrderGuard {
 public static long gen=1,op=1; public static boolean active; public static AdoptOutcome adopt;
 public static LayoutState state(){return new LayoutState();} public static long generation(){return gen;}
 public static boolean matches(LayoutState.Token token){return token!=null&&token.layoutGeneration()==gen&&token.operationId()==op;}
 public static boolean canRestoreLocal(LayoutState.Token token){return !active&&matches(token);}
 public static AdoptOutcome lastAdopt(){return adopt;} public static void clearAdopt(){adopt=null;op++;}
 public record AdoptOutcome(String message){}
}''',
            'com/immortaladdon/orderguard/OrderGuardMod.java': '''package com.immortaladdon.orderguard;
public final class OrderGuardMod { public static final String MODID="orderguard",PREFIX="[orderguard] "; public static int restores;
 public static void restoreLocalLayout(LayoutState.Token expected){if(OrderGuard.canRestoreLocal(expected)){restores++;OrderGuard.gen++;}} }''',
            'com/immortaladdon/orderguard/net/LayoutSync.java': '''package com.immortaladdon.orderguard.net;
import com.immortaladdon.orderguard.*; import net.minecraft.network.Connection;
public final class LayoutSync { public static Connection current;
 public static boolean clearClientSession(Connection expected){if(expected==null||current!=expected)return false;current=null;return true;}
 public static boolean clearClientSession(LayoutState.Token expected){if(!OrderGuard.canRestoreLocal(expected)||(current!=null&&current.isConnected()))return false;current=null;return true;}
}''',
            'com/immortaladdon/orderguard/content/ContentClientState.java': 'package com.immortaladdon.orderguard.content; public final class ContentClientState {public static int clears;public static void clear(){clears++;}}',
        })
        files = []
        for name, content in sources.items():
            path=out/'ports'/name; path.parent.mkdir(parents=True,exist_ok=True); path.write_text(content,encoding='utf-8'); files.append(path)
        result['generatedPorts'] = [{'path': str(path), 'sha256': sha256_file(path)} for path in files]
        permanent = [Path(__file__).resolve(), PROJECT/'tools/core_input.py', PROJECT/'tools/login_client_ports.py', PROJECT/'tools/ClientRestoreHarness.java']
        if not args.release_fixture: permanent.append(args.client_source.resolve(strict=True))
        result['sourceInputs'] = [{'path': str(path), 'sha256': sha256_file(path), 'role': 'tool' if 'tools' in path.parts else 'production'} for path in permanent]
        identity = hashlib.sha256(json.dumps(result['sourceInputs'], sort_keys=True).encode('utf-8')).hexdigest()[:16]
        if args.release_fixture:
            artifact = args.release_fixture.resolve(strict=True)
            result['runtimeFixture'] = {'path': str(artifact), 'sha256': sha256_file(artifact)}
            classes=out/('release-classes-'+sha256_file(artifact)[:16]+'-'+identity)
            compile_args=['-cp', str(artifact)]
        else:
            classes=out/('source-classes-'+identity)
            compile_args=[str(args.client_source)]
        classes.mkdir(parents=True,exist_ok=True)
        runtime_cp=os.pathsep.join([str(classes), *([str(artifact)] if args.release_fixture else [])])
        env=dict(os.environ,JAVA_TOOL_OPTIONS='-Dfile.encoding=UTF-8',PYTHONIOENCODING='utf-8')
        def run(name, command):
            child=subprocess.run(list(map(str,command)),cwd=out,env=env,capture_output=True,text=True,encoding='utf-8',errors='replace')
            log=out/(name+'.log');log.write_text(child.stdout+child.stderr,encoding='utf-8')
            record={'name':name,'status':'PASS' if child.returncode==0 else 'FAIL','returncode':child.returncode,'log':str(log),
                    'checks':sum(line.startswith('PASS ') for line in child.stdout.splitlines())};result['groups'].append(record)
            if child.returncode:
                print((child.stdout+child.stderr)[-6000:],file=sys.stderr)
                raise subprocess.CalledProcessError(child.returncode,command)
            print('PASS', name, flush=True)
        run('compile',[args.java_home/'bin/javac.exe','-encoding','UTF-8','-proc:none','-d',classes,*files,*compile_args,PROJECT/'tools/ClientRestoreHarness.java'])
        run('client-restore',[args.java_home/'bin/java.exe','-cp',runtime_cp,'ClientRestoreHarness',
                              *(['--expect-artifact',artifact] if args.release_fixture else [])])
        result['status']='PASS'
    except Exception as failure:
        result['error']=type(failure).__name__+': '+str(failure);print(result['error'],file=sys.stderr)
    finally:
        summary_path.parent.mkdir(parents=True,exist_ok=True);summary_path.write_text(json.dumps(result,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
        print('CLIENT RESTORE SUMMARY',summary_path,result['status'],flush=True)
    return 0 if result['status']=='PASS' else 1


if __name__ == '__main__':
    raise SystemExit(main())
