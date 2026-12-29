"""Import public client configuration from the sibling RS checkout at build time.
Never read device profiles or personal tokens. Private deployments may override each field.
"""
import json,os,sys,re
from pathlib import Path
default=Path(__file__).resolve().parents[2]/"YandexMusicRS"
if not default.is_dir():default=default.with_name("YandereMusic")  # Previous checkout name
src=Path(os.environ.get("RS_ROOT",default))/"crates/core/src/api/client.rs"
source=src.read_text() if src.is_file() else ""
dest=Path(sys.argv[1])/"ApiConfig.java"
lines=["package app.local.yandexmusicbld;","final class ApiConfig {"]
for name in ("OAUTH_CLIENT_ID","OAUTH_CLIENT_SECRET","ANDROID_CLIENT","ANDROID_APP_CLIENT","SIGN_KEY"):
 match=re.search(r"pub const "+name+r': &str = "([^"]+)";',source)
 v=os.environ.get("BLD_"+name) or (match.group(1) if match else "")
 if not v and name=="ANDROID_APP_CLIENT":v=os.environ.get("BLD_ANDROID_CLIENT","")
 if not v:raise SystemExit("Set RS_ROOT or BLD_"+name+" to build the online client")
 lines.append("    static final String "+name+"="+json.dumps(v)+";")
dest.write_text("\n".join(lines)+"\n}\n")
dest.chmod(0o600)
