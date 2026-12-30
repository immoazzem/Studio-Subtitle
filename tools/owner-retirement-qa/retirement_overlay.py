"""Disposable app overlays; actual normal transfer code, no installed-code edits or fallback release."""
def replace(s,old,new):
    if s.count(old)!=1: raise ValueError("ambiguous owner-retirement overlay: "+old[:100])
    return s.replace(old,new)

def admission_slot(s):
    s=replace(s,'    private void requireVacant() throws Held {', '''    private void requireNoRetirement() throws IOException {
        if(attributes(root.resolve("studio-transfer-retire-permit"))!=null ||
                attributes(root.resolve("studio-transfer-retire-decision"))!=null)throw occupied();
    }
    // In this single-generation exercise absence is not a clean slate when either
    // original job storage or rolling enrollment survives. Never recreate over a lost owner.
    private boolean unknownJobInventory() throws IOException {
        if(attributes(root.resolve("studio-epoch-enrollment"))!=null ||
                attributes(root.resolve("studio-epoch-banks"))!=null)return true;
        try(DirectoryStream<Path> dirs=Files.newDirectoryStream(root,"studio-model-job-*")){
            return dirs.iterator().hasNext();
        }
    }
    private void requireVacant() throws Held {''')
    s=replace(s,'try { if(attributes(marker)==null) return; }','try { requireNoRetirement(); if(attributes(marker)==null && !unknownJobInventory()) return; }')
    s=replace(s,'return locked(()->{requireExact(generation,model);return new BoundModelJob','return locked(()->{requireNoRetirement();requireExact(generation,model);return new BoundModelJob')
    s=replace(s,'requireExact(generation,model);\n            try(BoundModelJob job=new BoundModelJob(root,generation,model)){operation.run(job);}',
        'requireNoRetirement();requireExact(generation,model);\n            try(BoundModelJob job=new BoundModelJob(root,generation,model)){operation.run(job);}')
    s=replace(s,'requireExact(generation,model);\n            try(BoundModelJob job=new BoundModelJob(root,generation,model)){\n                job.terminal();',
        'requireNoRetirement();requireExact(generation,model);\n            if(model==OwnedFixtureWorker.SPEC)throw occupied(); // nothing unlinks the original owner\n            try(BoundModelJob job=new BoundModelJob(root,generation,model)){\n                job.terminal();')
    end='''    // Only this diagnostic adapter uses these; lock order is never inverted.
    void qaRetirement(UUID generation,OwnedStep work)throws IOException {
        locked(()->{
            requireExact(generation,OwnedFixtureWorker.SPEC);
            try(BoundModelJob job=new BoundModelJob(root,generation,OwnedFixtureWorker.SPEC)){work.run(job);}
            return null;
        });
    }
    void qaRetiredProvider(Step idle,Step enqueue)throws IOException {
        locked(()->{QaOwnerHandoff.admit(root,idle,enqueue);return null;});
    }
'''
    assert s.endswith("}\n")
    return s[:-2]+end+"}\n"

def model_admission(s):
    return replace(s,'    fun acquireOwned(','''    internal fun qaRetiredProvider(enqueue:()->Unit) {
        inDefaultProcess()
        slot.qaRetiredProvider({ requireLegacyIdle() }, { enqueue() })
    }
    fun acquireOwned(''')

def transfer(s):
    s=replace(s,'    suspend fun fetch(','''    // Only one independently pinned, neutral loopback resource qualifies for the test handoff.
    // Other models, backup/restore, and continue-only observers retain normal (blocked) admission.
    private fun qaProvider(m:StudioModels.Model)=m.name=="qa-retirement-provider.bin" &&
        m.url=="http://127.0.0.1:37371/retirement-provider" && m.bytes==4194304L &&
        m.sha=="342928e7f6607489ad263aa27da11204fabc837f9a545cdf2cf7c3679ae900ef"

    suspend fun fetch(''')
    return replace(s,'try { admission.legacy { enqueueMissing(models, replace, checkTransfer) } }','''try {
                if (models.size == 1 && qaProvider(models.single()))
                    admission.qaRetiredProvider { enqueueMissing(models, replace, checkTransfer) }
                else admission.legacy { enqueueMissing(models, replace, checkTransfer) }
            }''')
