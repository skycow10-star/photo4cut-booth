import sys, numpy as np
from PIL import Image
def bands(mask1d, minlen):
    out=[];s=None
    for i,v in enumerate(list(mask1d)+[False]):
        if v and s is None: s=i
        if not v and s is not None:
            if i-s>=minlen: out.append((s,i))
            s=None
    return out
def detect(im):
    a=np.asarray(im.convert('RGB')).astype(int)
    white=(a.min(axis=2)>=246)
    H,W=white.shape
    rowfrac=white[:,int(W*.2):int(W*.8)].mean(axis=1)
    rb=bands(rowfrac>0.97, H//40)
    # x extent from first slot
    colfrac=np.concatenate([white[a:b] for a,b in rb[:4]]).mean(axis=0)
    cb=bands(colfrac>0.8, W//4)
    return rb,cb[0]
def piece(src_len, src_pts, dst_pts):
    return list(zip(src_pts[:-1],src_pts[1:],dst_pts[:-1],dst_pts[1:]))
def remap(im, axis, segs, out_len):
    parts=[]
    for s0,s1,d0,d1 in segs:
        if d1<=d0: continue
        if axis==1: c=im.crop((0,s0,im.width,max(s1,s0+1))).resize((im.width,d1-d0),Image.LANCZOS)
        else: c=im.crop((s0,0,max(s1,s0+1),im.height)).resize((d1-d0,im.height),Image.LANCZOS)
        parts.append(c)
    if axis==1:
        o=Image.new('RGB',(im.width,out_len));y=0
        for p in parts:o.paste(p,(0,y));y+=p.height
    else:
        o=Image.new('RGB',(out_len,im.height));x=0
        for p in parts:o.paste(p,(x,0));x+=p.width
    return o
src,dst=sys.argv[1],sys.argv[2]
im=Image.open(src).convert('RGB')
rb,(x0,x1)=detect(im)
print(src[-30:],'rows',rb,'cols',(x0,x1),im.size)
H=im.height
sy=[0];dy=[0]
for i in range(4):
    sy+= [rb[i][0], rb[i][1]]; dy+=[80+724*i, 80+724*i+664]
if len(rb)>=5:
    sy+=[rb[4][0],rb[4][1]]; dy+=[2990,3540]
sy.append(H);dy.append(3600)
im2=remap(im,1,piece(H,sy,dy),3600)
im3=remap(im2,0,piece(im.width,[0,x0,x1,im.width],[0,120,1080,1200]),1200)
im3.save(dst,quality=88,optimize=True,progressive=True)
