"""Preserve tag spelling while formatting PE, SemVer and installer labels."""
import re
from typing import NamedTuple

_FIELD=r"(?:0|[1-9][0-9]{0,3})"
_STABLE=re.compile(rf"({_FIELD}(?:[.]{_FIELD}){{2}})(?:[.]({_FIELD}))?([a-zA-Z](?:[1-9][0-9]{{0,2}})?)?")


class ReleaseId(NamedTuple):
    numeric: str
    staged: str
    label: str


def release_id(tag: str) -> ReleaseId:
    word=re.fullmatch(rf"({_FIELD}(?:[.]{_FIELD}){{2}})[Ff][Ii][Xx]([1-9][0-9]{{0,2}})?",tag)
    if word and word[1]!="0.0.0":
        tag=word[1]+"."+(word[2] or "1")
    match=_STABLE.fullmatch(tag)
    if not match:
        raise ValueError("Invalid BLD release version")
    base,fix,letter=match.groups()
    if base=="0.0.0" and (not fix or fix=="0"):
        raise ValueError("Empty BLD release number")
    numeric=base+"."+(fix or "0")
    suffix=(fix or "")+(letter or "")
    staged=base+("+"+suffix if suffix else "")
    if letter:
        label=tag[:-len(letter)]+" "+letter.upper()
    elif fix and fix!="0":
        label=base+" FIX"+("" if fix=="1" else fix)
    else:
        label=tag
    return ReleaseId(numeric,staged,label)
