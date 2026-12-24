"""Sample from the unmodified official cached DecodingTask. Instrument only the actual
method returns, never feed editor-created token sequences into its full beam run."""
import torch
from whisper.decoding import DecodingOptions,DecodingTask

def write_beam_reference(model,mel,prompt,patience,sample_len,path):
    task=DecodingTask(model,DecodingOptions(language='ja',task='transcribe',temperature=0.,beam_size=2,
        patience=patience,fp16=False,without_timestamps=False,max_initial_timestamp=0.,prompt=prompt,sample_len=sample_len))
    begin=task.sample_begin
    rows=[];steps=0;natural=False;sources=[]
    def ids(xs):return ','.join(map(str,xs)) or '-'
    def line(*xs):rows.append('\t'.join(str(v) for v in xs))
    move=task.inference.rearrange_kv_cache
    update=task.decoder.update
    finalize=task.decoder.finalize
    rank=task.sequence_ranker.rank
    def monitor_move(indices):
        sources[:]=indices
        return move(indices)
    def monitor_update(tokens,logits,sums):
        nonlocal steps,natural
        nxt,complete=update(tokens,logits,sums)
        steps+=1;natural=complete
        line('STEP',steps,int(complete),ids(sources))
        for seq,score in zip(nxt.tolist(),sums.tolist()):line('LIVE',ids(seq[begin:]),score)
        for seq,score in task.decoder.finished_sequences[0].items():
            assert seq[-1]==task.tokenizer.eot
            line('FIN',ids(seq[begin:-1]),score)
        return nxt,complete
    def monitor_finalize(tokens,sums):
        before=len(task.decoder.finished_sequences[0])
        seqs,sc=finalize(tokens,sums)
        line('PAD',len(seqs[0])-before)
        for seq,score in zip(seqs[0],sc[0]):
            assert seq[-1]==task.tokenizer.eot
            line('CAND',ids(seq.tolist()[begin:-1]),score)
        return seqs,sc
    def monitor_rank(tokens,sums):
        ranked=rank(tokens,sums);line('WIN',ranked[0]);return ranked
    task.inference.rearrange_kv_cache=monitor_move
    task.decoder.update=monitor_update;task.decoder.finalize=monitor_finalize;task.sequence_ranker.rank=monitor_rank
    result=task.run(mel)[0]
    assert sample_len or natural, 'not a natural completion; cannot claim complete recognition'
    line('RESULT',ids(result.tokens),result.avg_logprob,result.no_speech_prob)
    path.write_text('\n'.join(rows)+'\n')
    print('OFFICIAL_CACHED_BEAM2',path.parent.name,path.name,'steps',steps,'natural',natural,
          'winnerIDs',len(result.tokens),'timestampIDs',sum(x>=task.tokenizer.timestamp_begin for x in result.tokens),
          'decodedChars',len(result.text),flush=True)

