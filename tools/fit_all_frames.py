"""드라이브의 무늬 프레임 PNG를 앱 사진 칸(1200x3600)에 맞춘 JPG로 일괄 변환해요.
사용법: python tools/fit_all_frames.py "X:/인생네컷"
"""
import sys, glob, os, subprocess
MAP={'01':'spring','02':'grid','04':'film','05':'check','06':'doodle','07':'animal','08':'strawberry',
     '09':'clover','10':'dream','11':'squirrel','12':'xmaswhite','13':'xmasnight','14':'aurora'}
src=sys.argv[1];here=os.path.dirname(os.path.abspath(__file__));out=os.path.join(here,'..','img')
for f in sorted(glob.glob(os.path.join(src,'프레임*.png'))):
    n=os.path.basename(f)[3:5]
    if n in MAP:
        subprocess.run([sys.executable,os.path.join(here,'fit_frame.py'),f,os.path.join(out,'frame_'+MAP[n]+'.jpg')],check=True)
