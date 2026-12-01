"""Execute release card handlers with isolated services; no game launch or production class replacement."""
from pathlib import Path
import argparse
import hashlib
import json
import os
import re
import zipfile
import run_checks as checks

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--java-home', type=Path, default=Path('D:/java17'))
parser.add_argument('--release', type=Path)
args = parser.parse_args()
project, game = checks.PROJECT, checks.GAME
version = re.search(r'^mod_version=(.+)$', (project / 'gradle.properties').read_text(encoding='utf-8'), re.M).group(1).strip()
release = (args.release or project / f'build/libs/immortal-序衡.{version}.jar').resolve()
out = project / 'build/card-action-checks'
source, classes = out / 'stubs', out / 'classes'
classes.mkdir(parents=True, exist_ok=True)
with zipfile.ZipFile(release) as jar:
    tags = json.loads(jar.read('data/orderguard/profiles/public13.json'))['tags']
stubs = {
    'net/minecraft/world/entity/player/Player.java': 'package net.minecraft.world.entity.player; public class Player {}',
    'net/minecraft/server/level/ServerPlayer.java': 'package net.minecraft.server.level; public class ServerPlayer extends net.minecraft.world.entity.player.Player {}',
    'net/minecraft/nbt/CompoundTag.java': 'package net.minecraft.nbt; public class CompoundTag {}',
    'com/tearhpi/immortal/profession/Talent.java': 'package com.tearhpi.immortal.profession; public record Talent(boolean allowed) {}',
    'com/immortaladdon/orderguard/content/ContentGate.java': 'package com.immortaladdon.orderguard.content; public final class ContentGate { public static boolean talent(com.tearhpi.immortal.profession.Talent talent) { return talent == null || talent.allowed(); }}',
    'com/tearhpi/immortal/profession/TalentRoller.java': 'package com.tearhpi.immortal.profession; public final class TalentRoller { public static java.util.List<String> TAGS = java.util.List.of(' + ','.join(json.dumps(tag, ensure_ascii=False) for tag in tags) + '); }',
    'com/tearhpi/immortal/profession/ProfessionService.java': '''package com.tearhpi.immortal.profession;
import net.minecraft.server.level.ServerPlayer;
public final class ProfessionService {
 public static int confirmCalls, rollCalls, syncCalls, lastChoice;
 public static String lastTag; public static boolean nextResult = true;
 public static void reset() { confirmCalls=rollCalls=syncCalls=0; lastChoice=-1; lastTag=null; }
 public static boolean confirm(ServerPlayer player,int choice) { confirmCalls++; lastChoice=choice; return nextResult; }
 public static boolean roll(ServerPlayer player,String tag) { rollCalls++; lastTag=tag; return nextResult; }
 public static void sync(ServerPlayer player) { syncCalls++; }
}''',
}
for name, content in stubs.items():
    path = source / name
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content, encoding='utf-8')
profile = json.loads((game / (game.name + '.json')).read_text(encoding='utf-8'))
libraries = game.parents[1] / 'libraries'
jars = [libraries / item['downloads']['artifact']['path'] for item in profile['libraries']
        if item.get('downloads', {}).get('artifact', {}).get('path') and item.get('name', '').startswith('org.spongepowered:mixin:')]
classpath = os.pathsep.join(map(str, [classes, release, *jars]))
checks.run(args.java_home / 'bin/javac.exe', ['-encoding', 'UTF-8', '-proc:none', '-cp', classpath, '-d', classes,
           *sorted(source.rglob('*.java')), project / 'tools/CardActionHarness.java'])
print('CARD HANDLER RELEASE SHA-256', hashlib.sha256(release.read_bytes()).hexdigest(), flush=True)
checks.run(args.java_home / 'bin/java.exe', ['-cp', classpath, 'CardActionHarness'])
