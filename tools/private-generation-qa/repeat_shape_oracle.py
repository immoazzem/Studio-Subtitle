"""External fixed-shape ledger for two synthetic staged namespaces. No publication code."""
UNIT=4096
FLOOR=32<<20
SHAPE="studio-quote-sample-"
P="g-aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa.bin"
C="g-bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb.bin"
SMALL=("base.creation","base.owner","active","operation","retire.ready","retire.issuance","pointer.next")
LOCK=("readers.lock","writer.lock")
SIZES={1:24607,2:57391,3:98333}
def layout(n):
    return {P:SIZES[n-1],C:SIZES[n],**{k:512 for k in SMALL},**dict.fromkeys(LOCK,0)}
