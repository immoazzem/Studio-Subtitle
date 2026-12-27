#!/usr/bin/env python3
"""Build an untrained 1-layer Hunyuan GGUF. Greedy CPU inference emits the letter A and then EOS."""
import math
import struct
import sys
from pathlib import Path

def pack(fmt, *xs):
    return struct.pack('<' + fmt, *xs)

def string(value):
    data = value.encode('utf-8')
    return pack('Q', len(data)) + data

metadata = []
def record(key, ty, data):
    metadata.append(string(key) + pack('I', ty) + data)

def uint(key, value): record(key, 4, pack('I', value))
def number(key, value): record(key, 6, pack('f', value))
def text(key, value): record(key, 8, string(value))
def boolean(key, value): record(key, 7, pack('?', value))

def array(key, ty, values):
    record(key, 9, pack('IQ', ty, len(values)) + b''.join(
        string(x) if ty == 8 else pack('i', x) for x in values))

arch = 'hunyuan-dense'
E, F, H, D = 64, 128, 2, 32
text('general.architecture', arch)
text('general.name', 'Studio neutral generated Hunyuan load fixture')
uint('general.file_type', 0)
uint('general.alignment', 32)
for key, value in {'context_length': 1536, 'embedding_length': E, 'block_count': 1,
                   'feed_forward_length': F, 'attention.head_count': H,
                   'attention.head_count_kv': H, 'rope.dimension_count': D}.items():
    uint(arch + '.' + key, value)
number(arch + '.attention.layer_norm_rms_epsilon', 1e-5)
number(arch + '.rope.freq_base', 10000)
visible = set(range(33,127)) | set(range(161,173)) | set(range(174,256))
tokens, extra = [], 0
for n in range(256):
    if n in visible:
        tokens.append(chr(n))
    else:
        tokens.append(chr(256 + extra))
        extra += 1
tokens += ['<｜hy_begin▁of▁sentence｜>', '<｜hy_User｜>', '<｜hy_Assistant｜>', '<|endoftext|>', 'aa']
assert tokens[65] == 'A'
V = len(tokens)
text('tokenizer.ggml.model', 'gpt2')
text('tokenizer.ggml.pre', arch)
array('tokenizer.ggml.tokens', 8, tokens)
array('tokenizer.ggml.token_type', 5, [1]*256 + [3]*4 + [1])
array('tokenizer.ggml.merges', 8, ['a a'])
uint('tokenizer.ggml.bos_token_id', 256)
uint('tokenizer.ggml.eos_token_id', 259)
boolean('tokenizer.ggml.add_bos_token', False)
boolean('tokenizer.ggml.add_eos_token', False)
uint(arch + '.vocab_size', V)

tensors = []
def weight(name, dims, values=None, fill=0.0):
    n = math.prod(dims)
    data = [fill]*n if values is None else values
    assert len(data) == n
    tensors.append((name + '.weight', dims, pack(str(n)+'f', *data)))

embedding = [0.]*(V*E)
for token in range(V):
    embedding[token*E + (1 if token == 65 else 0)] = 1.
head = [0.]*(V*E)
head[65*E] = head[259*E+1] = 1.
weight('token_embd', (E,V), embedding)
weight('output_norm', (E,), fill=1.)
weight('output', (E,V), head)
for name in ('attn_norm','ffn_norm'):
    weight('blk.0.'+name, (E,), fill=1.)
for name in ('attn_q_norm','attn_k_norm'):
    weight('blk.0.'+name, (D,), fill=1.)
for name in ('attn_q','attn_k','attn_v','attn_output'):
    weight('blk.0.'+name, (E,E))
for name in ('ffn_gate','ffn_up'):
    weight('blk.0.'+name, (E,F))
weight('blk.0.ffn_down', (F,E))

entries, data = [], bytearray()
for name, dims, raw in tensors:
    entries.append(string(name) + pack('I', len(dims)) + pack('Q'*len(dims), *dims) + pack('IQ',0,len(data)))
    data.extend(raw)
    data.extend(bytes((-len(data))%32))
header = b'GGUF' + pack('IQQ',3,len(tensors),len(metadata)) + b''.join(metadata) + b''.join(entries)
target = Path(sys.argv[1])
target.write_bytes(header + bytes((-len(header))%32) + data)
assert len(tensors)==14 and target.stat().st_size < 512*1024
print('Generated neutral, untrained Hunyuan GGUF:', len(tensors), 'F32 tensors,', target.stat().st_size, 'bytes')
