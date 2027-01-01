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
import gzip
with gzip.open('Desktop/filters.dat','wb') as f:
 f.write(mu.mem_read(0,0xec000))
 f.write(struct.pack('<i',len(hooks)))
 for k,v in hooks.items():f.write(struct.pack('<IB',k,len(v))+v.encode())
