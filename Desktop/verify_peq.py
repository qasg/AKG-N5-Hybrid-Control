# Run at the project root after N5Control.exe --selftest. Requires unicorn and pyelftools.
from elftools.elf.elffile import ELFFile
e=ELFFile(open('Android/app/src/main/jniLibs/arm64-v8a/libnative-peq.so','rb'))
sym={s.name:s.entry.st_value for s in e.get_section_by_name('.dynsym').iter_symbols()}
import unicorn as u,struct,math
from unicorn.arm64_const import *
mu=u.Uc(u.UC_ARCH_ARM64,u.UC_MODE_ARM)
mu.mem_map(0,0x3000000)
for seg in e.iter_segments():
 if seg.header.p_type=='PT_LOAD':mu.mem_write(seg.header.p_vaddr,seg.data())
hooks={}
for name in ['.rela.dyn','.rela.plt']:
 sec=e.get_section_by_name(name)
 for r in sec.iter_relocations():
  key=e.get_section(sec.header.sh_link).get_symbol(r.entry.r_info_sym).name
  addr=sym.get(key,0)+r.entry.r_addend
  if not addr and key:
   addr=0x2000000+4*len(hooks)
   hooks[addr]=key
   mu.mem_write(addr,bytes.fromhex('c0035fd6'))
  mu.mem_write(r.entry.r_offset,struct.pack('<Q',addr%2**64))
def d(v):return struct.unpack('<Q',struct.pack('<d',v))[0]
def rd(k):return struct.unpack('<d',struct.pack('<Q',mu.reg_read(UC_ARM64_REG_D0+k)))[0]
heap=0x2200000
def hook(mu,a,*args):
 global heap
 k=hooks[a]
 x,y,z=[mu.reg_read(UC_ARM64_REG_X0+i) for i in range(3)]
 if k=='__android_log_print' or k=='free':return
 if k in ('memset','memcpy','memmove','__memcpy_chk','__memset_chk'):
  mu.mem_write(x,bytes([y&255])*z if 'set' in k else bytes(mu.mem_read(y,z)))
 elif k in ('malloc','calloc'):
  amt=x*y if k=='calloc' else x
  mu.reg_write(UC_ARM64_REG_X0,heap);mu.mem_write(heap,bytes(amt));heap+=(amt+15)&~15
 elif k in ('pow','atan2','fmod','hypot'):mu.reg_write(UC_ARM64_REG_D0,d(getattr(math,k)(rd(0),rd(1))))
 elif hasattr(math,k):mu.reg_write(UC_ARM64_REG_D0,d(getattr(math,k)(rd(0))))
 elif k=='sincos':
  mu.mem_write(x,struct.pack('<d',math.sin(rd(0))));mu.mem_write(y,struct.pack('<d',math.cos(rd(0))))
 elif k=='qsort':
  from functools import cmp_to_key
  arr=[bytes(mu.mem_read(x+i*z,z)) for i in range(y)]
  if mu.reg_read(UC_ARM64_REG_X3)==0x69670:arr.sort(key=cmp_to_key(lambda a,b:int(struct.unpack('<d',b[8:])[0]-struct.unpack('<d',a[8:])[0])))
  else: arr.sort(key=lambda a:struct.unpack('<i',a[:4])[0])
  mu.mem_write(x,b''.join(arr))
 elif k=='round':mu.reg_write(UC_ARM64_REG_D0,d(round(rd(0))))
 else:raise Exception(k)
mu.hook_add(u.UC_HOOK_CODE,hook,begin=0x2000000,end=0x2100000)
mu.reg_write(UC_ARM64_REG_TPIDR_EL0,0x2180000)
def call(n,x=[0],fp=[]):
 for i,v in enumerate(x):mu.reg_write(UC_ARM64_REG_X0+i,v)
 for i,v in enumerate(fp):mu.reg_write(UC_ARM64_REG_D0+i,d(v))
 mu.reg_write(UC_ARM64_REG_LR,0x2100000);mu.reg_write(UC_ARM64_REG_SP,0x2fff000)
 mu.emu_start(sym[n],0x2100000,timeout=8000000)
 assert mu.reg_read(UC_ARM64_REG_PC)==0x2100000,(n,hex(mu.reg_read(UC_ARM64_REG_PC)))
 return mu.reg_read(UC_ARM64_REG_X0)
def gen(rate,gains):
 global heap
 heap=0x2200000
 call('setParam',[0,10,0,0,1],[rate])
 for i,f in enumerate([32,64,125,250,500,1000,2000,4000,8000,16000]):call('set_peq_point',[0,i],[f,gains[i]/2,f])
 assert call('generate_cofe')==0
 assert call('change_rescale_cofe',[0],[-sum(max(0,g) for g in gains)/2])==0
 size=call('get_cofe_count')
 assert size==103,size
 return bytes(mu.mem_read(call('get_cofe_param'),size*2))

out=open("peq-test.bin","rb").read()
for i,rate in enumerate([44100,88200,48000,96000]):
 q=out[9+i*210:215+i*210];native=gen(rate,[-4,-2,-2,-1,0,0,0,0,0,0]);assert q==native,rate;print(rate,"PASS",flush=True)
