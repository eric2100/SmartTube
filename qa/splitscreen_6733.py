#!/usr/bin/env python3
import subprocess, sys, pathlib, re, time, json
out=pathlib.Path(sys.argv[1]); out.mkdir(parents=True,exist_ok=True)
pkg='app.smarttube.fdroid'
splash=pkg+'/com.liskovsoft.smartyoutubetv2.tv.ui.main.SplashActivity'
settings='com.android.settings/.Settings'
def adb(*args, binary=False, timeout=60):
    q=subprocess.run(['adb',*args],capture_output=True,timeout=timeout)
    if binary:return q.stdout
    s=q.stdout.decode(errors='replace')+q.stderr.decode(errors='replace')
    print('ADB', ' '.join(args), q.returncode, s[:1500], flush=True)
    return s
def sh(*args):return adb('shell',*args)
def capture(label):
    a=adb('shell','dumpsys','activity','activities',binary=True).decode(errors='replace')
    m=adb('shell','dumpsys','media_session',binary=True).decode(errors='replace')
    (out/(label+'-activities.txt')).write_text(a);(out/(label+'-media.txt')).write_text(m)
    (out/(label+'.png')).write_bytes(adb('exec-out','screencap','-p',binary=True))
    # Report reality, not screenshots alone: activity mode and task identity.
    lines=[l.strip() for l in a.splitlines() if re.search(r'RootTask|^\s*Task\{|mResumedActivity|mTopResumedActivity|topResumedActivity|mFocusedApp|mFocusedRootTask|app.smarttube.fdroid|com.android.settings',l)]
    print('ACTIVITIES',label,'\n'+'\n'.join(lines[:60]),flush=True)
    return a,m
def pane(a, target):
    # API30 dumpsys may use root stack or task headings for windowing modes.
    mode=None
    for l in a.splitlines():
        if re.search(r'RootTask|\bStack\s+#|\bTask\{',l):
            match=re.search(r'(?:windowingMode|mode)=([\w-]+)',l)
            if match:mode=match.group(1)
        if target in l and ('Hist #' in l or 'topResumedActivity' in l or 'mResumedActivity' in l or 'topActivity' in l):
            if mode in ('split-screen-secondary','split-screen-primary','split_screen_secondary','split_screen_primary','3','4'):
                return mode
    return None
def playback_position(m):
    # Locate the actual app media session, not other sessions.
    for block in re.split(r'\n(?=\s{2,8}\S[^\n]*\(userId=)',m):
        if pkg not in block:continue
        for l in block.splitlines():
            match=re.search(r'PlaybackState\s*\{state=3,\s*position=(\d+)',l)
            if match:return int(match.group(1))
    # app's session dumps normally contain package= and state in nearby lines.
    for match in re.finditer(r'package='+re.escape(pkg)+r'\b',m):
        part=m[match.start():match.start()+1600]
        v=re.search(r'PlaybackState\s*\{state=3,\s*position=(\d+)',part)
        if v:return int(v.group(1))
    return None
def check(label,a,m,activity=None):
    p=pane(a,pkg); c=pane(a,'com.android.settings')
    ok=bool(p and c and p!=c and (not activity or activity in a))
    print('CHECK',label,'SmartTube=',p,'companion=',c,'activity=',activity,'=',ok,flush=True)
    return ok
def launch(data=None,mode=None):
    args=['am','start','-W']
    if mode:args+=['--windowingMode',str(mode)]
    if data:args+=['-a','android.intent.action.VIEW','-d',data]
    else:args+=['-a','android.intent.action.MAIN','-c','android.intent.category.LAUNCHER']
    args+=['-n',splash]
    sh(*args)
sh('wm','size','1280x800');sh('wm','density','160');sh('settings','put','system','accelerometer_rotation','0');sh('settings','put','system','user_rotation','1')
sh('settings','get','global','force_resizable_activities')
sh('input','keyevent','KEYCODE_WAKEUP');sh('wm','dismiss-keyguard')
sh('am','force-stop',pkg);sh('am','start','-W','--windowingMode','3','-n',settings)
time.sleep(4);launch(mode=4);time.sleep(12)
a,m=capture('01-browse')
browse=check('browse',a,m,'BrowseActivity')
# Search entrypoint invokes the real application SearchPresenter.
launch('youtube://search?query=Apollo%2011%20For%20All%20Mankind%20NASA')
time.sleep(15);a,m=capture('02-search');search=check('search',a,m,'SearchTagsActivity')
# Video is explicitly public-use U.S. Government NASA footage, NASA-TM-110622.
# NASA catalogue: https://ntrs.nasa.gov/citations/19950022986
launch('https://www.youtube.com/watch?v=M9uHmRFmrx4')
for i in range(6):
    time.sleep(10); a,m=capture('03-play-wait-'+str(i))
    pos=playback_position(m)
    if pos is not None:break
play=check('playback',a,m,'PlaybackActivity');p0=playback_position(m)
time.sleep(12); a,m=capture('04-progress');p1=playback_position(m)
print('MEDIA_POSITIONS',p0,p1,flush=True)
progress=bool(p0 is not None and p1 is not None and p1>p0)
# Touch companion Settings pane in actual split-screen; landscape expected,
# primary may be left or top. Determine from UI's actual root-bounds.
# Settings root launched primary; tap left top quadrant.
sh('input','tap','180','200');time.sleep(10);a,m=capture('05-focus-companion')
p2=playback_position(m);focus=check('focus-other',a,m,'PlaybackActivity') and p1 is not None and p2 is not None and p2>p1
# Drag existing split divider within physical screen, not a forced resize override.
sh('input','swipe','640','400','790','400','600');time.sleep(8)
a,m=capture('06-divider');p3=playback_position(m)
resize=check('divider',a,m,'PlaybackActivity') and p2 is not None and p3 is not None and p3>p2
# Refocus player and Back via actual input.
sh('input','tap','1080','400');sh('input','keyevent','KEYCODE_BACK');time.sleep(4)
a,m=capture('07-back')
back=bool(pane(a,pkg) and pane(a,'com.android.settings') and 'PlaybackActivity' not in '\n'.join(l for l in a.splitlines() if 'mResumedActivity' in l or 'topResumedActivity' in l))
# Fullscreen/PiP diagnostics, not falsely asserted.
sh('input','swipe','790','400','1','400','700');time.sleep(5);a,m=capture('08-fullscreen-attempt')
sh('input','keyevent','KEYCODE_HOME');time.sleep(4);capture('09-home-pip-attempt')
adb('logcat','-d','-t','1500',timeout=120)
(out/'logcat.txt').write_bytes(adb('logcat','-d','-t','5000',binary=True,timeout=120))
result=dict(browse=browse,search=search,playback_pane=play,progress=progress,focus_with_progress=focus,divider_with_progress=resize,back_pane=back,positions=[p0,p1,p2,p3])
(out/'result.json').write_text(json.dumps(result,indent=2))
print('RESULT',json.dumps(result),flush=True)
# Even base must produce evidence; candidate's unverified stages remain a failed QA job.
sys.exit(0 if all([browse,search,play,progress,focus,resize,back]) else 2)
