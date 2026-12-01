"""Send one command to the disposable local validation server."""
from pathlib import Path
import argparse
import socket
import struct

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--server', type=Path, required=True)
parser.add_argument('command')
args = parser.parse_args()
properties = dict(line.split('=',1) for line in (args.server/'server.properties').read_text(encoding='utf-8').splitlines() if '=' in line and not line.startswith('#'))
with socket.create_connection(('127.0.0.1',int(properties['rcon.port'])),timeout=10) as connection:
    def receive():
        def exact(size):
            data=b''
            while len(data)<size:
                more=connection.recv(size-len(data))
                if not more: raise EOFError('RCON closed')
                data+=more
            return data
        size=struct.unpack('<i',exact(4))[0]; data=exact(size)
        return struct.unpack('<ii',data[:8]),data[8:-2].decode('utf-8',errors='replace')
    def send(index,kind,text):
        data=struct.pack('<ii',index,kind)+text.encode()+b'\0\0'
        connection.sendall(struct.pack('<i',len(data))+data)
        return receive()
    response,_=send(1,3,properties['rcon.password'])
    if response[0]==-1: raise RuntimeError('Validation RCON authentication failed')
    _,text=send(2,2,args.command);print(text)
