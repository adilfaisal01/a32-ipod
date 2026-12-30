#!/usr/bin/env bash
# FILE: debloat/a32_debloat.sh
# Galaxy A32 (SM-A325F) "iPod" build — reversible deGoogle/deSamsung debloat.
# Uses `pm uninstall --user 0` (removes the app from the user layer; /system untouched).
# Restore any package with:  a32_debloat.sh restore <pkg>   or   restore-all
# Usage: a32_debloat.sh apply | list | restore <pkg> | restore-all
set -u
SERIAL="${A32_SERIAL:-$(adb devices | awk 'NR>1 && $2=="device" {print $1; exit}')}"
[ -z "$SERIAL" ] && { echo "no device — set A32_SERIAL (see: adb devices)" >&2; exit 1; }
ADB="adb -s $SERIAL"

# --- Google layer (Play store/services/GSF + consumer apps) ---
GOOGLE="
com.android.vending
com.google.android.gms
com.google.android.gsf
com.google.android.youtube
com.google.android.gm
com.google.android.apps.maps
com.google.android.apps.messaging
com.google.android.apps.tachyon
com.google.android.apps.restore
com.google.android.setupwizard
com.google.android.apps.turbo
com.google.android.googlequicksearchbox
com.google.android.projection.gearhead
com.google.ar.core
com.google.android.adservices.api
com.google.android.as
com.google.android.as.oss
com.google.android.feedback
com.google.android.gms.location.history
com.google.android.gms.supervision
com.google.android.nearby.halfsheet
com.google.android.ondevicepersonalization.services
com.google.android.partnersetup
com.google.android.printservice.recommendation
com.google.android.syncadapters.calendar
com.google.android.tts
com.google.mainline.telemetry
com.google.android.apps.carrier.carrierwifi
com.google.audio.hearing.visualization.accessibility.scribe
"

# --- Samsung / OEM / preinstalled partner bloat ---
BLOAT="
com.facebook.appmanager
com.facebook.katana
com.facebook.services
com.facebook.system
com.microsoft.appmanager
com.microsoft.skydrive
com.opera.max.oem
com.hiya.star
com.diotek.sec.lookup.dictionary
com.aura.oobe.samsung
com.samsung.android.app.spage
com.samsung.android.app.settings.bixby
com.samsung.android.ardrawing
com.samsung.android.aremoji
com.samsung.android.arzone
com.samsung.android.visualars
com.samsung.android.game.gamehome
com.samsung.android.game.gametools
com.samsung.android.game.gos
com.samsung.android.kidsinstaller
com.samsung.android.samsungpass
com.samsung.android.samsungpassautofill
com.samsung.android.spayfw
com.samsung.knox.securefolder
com.sec.android.app.samsungapps
com.sec.android.app.ve.vebgm
com.samsung.android.scloud
com.samsung.android.smartswitchassistant
com.samsung.android.mateagent
com.samsung.android.smartmirroring
com.samsung.android.allshare.service.fileshare
com.samsung.android.allshare.service.mediashare
com.samsung.android.beaconmanager
com.samsung.android.aware.service
com.samsung.android.app.dressroom
com.samsung.android.themestore
com.samsung.android.themecenter
com.samsung.android.stickercenter
com.samsung.android.widget.pictureframe
com.samsung.android.app.routines
com.samsung.android.app.reminder
com.samsung.android.forest
com.samsung.android.app.cocktailbarservice
com.samsung.android.app.appsedge
com.samsung.android.app.taskedge
com.samsung.android.app.clipboardedge
com.samsung.android.app.sharelive
com.samsung.android.dynamiclock
com.samsung.android.messaging
com.samsung.android.mdx
com.samsung.android.mdx.kit
com.samsung.android.mdx.quickboard
com.samsung.android.privateshare
com.samsung.android.smartface
com.samsung.android.smartface.overlay
com.samsung.android.uds
com.sec.android.diagmonagent
com.samsung.android.dqagent
com.samsung.android.dsms
com.samsung.logwriter
com.samsung.android.sm.devicesecurity
com.samsung.android.app.updatecenter
com.samsung.android.app.watchmanagerstub
com.samsung.android.easysetup
com.samsung.android.inputshare
com.samsung.android.smartsuggestions
com.samsung.android.video
com.samsung.app.newtrim
com.samsung.storyservice
com.sec.android.easyMover.Agent
com.sec.android.easyonehand
com.sec.android.widgetapp.easymodecontactswidget
com.sec.android.widgetapp.webmanual
com.sec.android.app.billing
com.sec.android.app.magnifier
com.sec.android.app.quicktool
com.skms.android.agent
com.osp.app.signin
com.samsung.android.appseparation
com.samsung.android.bbc.bbcagent
com.sec.enterprise.knox.cloudmdm.smdms
com.samsung.android.mdm
"

# --- iPod strip: remove the phone-side launcher apps so it's a music-only device ---
IPOD="
com.android.chrome
com.samsung.android.dialer
com.samsung.android.app.contacts
com.samsung.android.calendar
com.sec.android.app.camera
com.sec.android.gallery3d
com.sec.android.app.myfiles
com.android.stk2
com.sec.mygalaxy.NEBangS
"

ALL="${GOOGLE} ${BLOAT} ${IPOD}"

case "${1:-}" in
  apply)
    ok=0; fail=0
    for p in $ALL; do
      if $ADB shell "pm path $p" 2>/dev/null | grep -q package:; then
        if $ADB shell "pm uninstall --user 0 $p" 2>/dev/null | grep -q Success; then ok=$((ok+1)); else fail=$((fail+1)); echo "FAIL $p"; fi
      else
        echo "skip (absent) $p"
      fi
    done
    echo "uninstalled=$ok failed=$fail"
    ;;
  restore)
    shift
    for p in "$@"; do $ADB shell "cmd package install-existing $p"; done
    ;;
  restore-all)
    for p in $ALL; do $ADB shell "cmd package install-existing $p" 2>/dev/null | tail -1; done
    ;;
  list)
    for p in $ALL; do echo "$p"; done
    ;;
  *)
    echo "usage: $0 apply | list | restore <pkg>... | restore-all"; exit 1;;
esac
