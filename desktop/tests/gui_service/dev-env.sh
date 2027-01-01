# Source inside an isolated test shell, no production secrets or credentials.
: "${BLD_DEV_OUT:?Set BLD_DEV_OUT to a dedicated scratch directory}"
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
SOURCE=$(realpath "${BLD_DEV_SOURCE:-$HERE/../..}")
TEST_OUT=$(realpath -m "$BLD_DEV_OUT")
export HERE SOURCE TEST_OUT
export HOME="$TEST_OUT/work-home" TMPDIR="$TEST_OUT/tmp"
export XDG_CACHE_HOME="$HOME/.cache" XDG_CONFIG_HOME="$HOME/.config" XDG_DATA_HOME="$HOME/.local/share"
export XDG_STATE_HOME="$HOME/.local/state"
export BLD_OUT="$TEST_OUT/build" BLOOD_JOBS=1 BLOOD_CPU=generic PYTHONDONTWRITEBYTECODE=1
unset BLD_OAUTH_CLIENT_ID BLD_OAUTH_CLIENT_SECRET BLD_SIGN_KEY BLD_ANDROID_CLIENT BLD_ANDROID_APP_CLIENT RS_ROOT BLD_MIRROR_ORIGIN BLD_MIRROR_CERT
export DIST="$BLD_OUT/linux/dist" BLD_GUI_FILES="$BLD_OUT/linux/dist/fixtures"
