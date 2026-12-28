"""Host-QA boundary: catalog, validated checkpoint, complete journal and live provider views."""
from dataclasses import dataclass


@dataclass(frozen=True)
class Asset:
    name: str
    source: str
    total: int
    pin: str


@dataclass(frozen=True)
class Prefix:
    asset: Asset
    gen: str
    key: tuple
    offset: int
    digest: str


@dataclass(frozen=True)
class Demand:
    asset: Asset
    row: int
    gen: str | None   # None means the older fixed .part path
    key: tuple | None  # pinned identity when a stage exists


@dataclass(frozen=True)
class Row:
    row: int
    source: str
    gen: str | None
    dest: str
    status: str
    count: int
    declared_total: int | None = None  # raw provider total; never filled from the expected pin


@dataclass(frozen=True)
class View:
    journal: tuple
    provider: tuple


@dataclass(frozen=True)
class Budget:
    actual_free: int
    capped_free: int
    unit: int
    legacy: int
    candidate: int
    new_legacy: int
    floor: int
    needed: int
