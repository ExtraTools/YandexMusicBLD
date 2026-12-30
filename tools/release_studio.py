"""Model and render the legacy Alpha prototype, independent of the app.
The shipped mobile WebPs are imported by tools/import_chrome.py.

blender -b --factory-startup -t 2 -P tools/release_studio.py -- /tmp/alpha
ffmpeg -i /tmp/alpha/atlas.png -c:v libwebp -quality 96 -pix_fmt yuva420p \
    -compression_level 6 /tmp/alpha/preview.webp

Four by four tiles, in reading order. Tiles 0-9 are digits, 10 is the point,
and tiles 12-13 together form the Alpha mark. The image is independent of the
current release. The native UI composes the installed or available number.
"""
import argparse
import math
import sys
from itertools import product
from pathlib import Path

import bpy
import numpy as np


def stroke(*points):
    """Sample a chain of cubic Beziers, with a round cap at either end."""
    out = [points[0]]
    assert (len(points)-1) % 3 == 0
    for i in range(0, len(points)-1, 3):
        a,b,c,d = np.asarray(points[i:i+4])
        for t in np.linspace(0,1,18)[1:]:
            out.append((1-t)**3*a+3*(1-t)**2*t*b+3*(1-t)*t*t*c+t**3*d)
    return np.asarray(out)


def loop(x, y, width, height, power=1, slant=0):
    t = np.linspace(0,2*np.pi,81)
    def bend(v):
        return np.sign(v)*np.abs(v)**power
    dy = height*bend(np.sin(t))
    return np.column_stack((x+width*bend(np.cos(t))+slant*dy,y+dy))


def strokes(i):
    # Numeral height including the silver stroke is one design unit.
    if i == 0:
        yield .112, loop(0,0,.276,.391,.81,.038)
    elif i == 1:
        yield .114, stroke((-.138,.298),(-.012,.358),(.101,.464),(.101,.336),
                          (.101,.062),(.101,-.173),(.101,-.39))
    elif i == 2:
        yield .103, stroke((-.255,.223),(-.196,.513),(.256,.453),(.256,.183),
                          (.256,.031),(.101,-.042),(-.083,-.163),
                          (-.179,-.23),(-.253,-.309),(-.263,-.39),
                          (-.201,-.395),(.151,-.395),(.265,-.395))
    elif i == 3:
        yield .102, stroke((-.245,.26),(-.11,.541),(.399,.366),(.184,.088),
                          (.127,.012),(.073,.017),(-.036,.013),
                          (.46,.019),(.276,-.489),(-.053,-.395),
                          (-.166,-.38),(-.225,-.327),(-.251,-.268))
    elif i == 4:
        yield .098, [(-.30,-.107),(.116,.397),(.116,-.4)]
        yield .098, [(-.30,-.107),(.285,-.107)]
    elif i == 5:
        yield .102, stroke((.221,.393),(.108,.393),(-.073,.393),(-.19,.393),
                          (-.208,.26),(-.21,.147),(-.226,.022),
                          (.19,.261),(.437,-.2),(.138,-.371),
                          (-.005,-.443),(-.166,-.395),(-.25,-.292))
    elif i == 6 or i == 9:
        sign = 1 if i == 6 else -1
        yield .097, sign*loop(.001,-.156,.267,.25)
        yield .098, sign*stroke((-.261,-.185),(-.33,.327),(-.032,.529),(.203,.322))
    elif i == 7:
        yield .106, [(-.264,.39),(.26,.39)]
        yield .106, stroke((.26,.39),(.033,.039),(-.059,-.046),(-.128,-.389))
    elif i == 8:
        yield .093, loop(0,.204,.234,.207)
        yield .095, loop(0,-.196,.266,.212)
    elif i == 10:
        yield .113, [(0,0),(0,0)]
    else:
        # A continuous loop and a calligraphic diagonal melt into a tapered
        # seven-point corona. The small inner gap survives reduction to 64 dp.
        yield .085, loop(-.51,-.008,.306,.372,.99,.39)
        yield .082, stroke((.062,.397),(-.047,.236),(-.201,-.144),(-.182,-.294),
                          (-.159,-.44),(-.053,-.38),(.023,-.243),
                          (.066,-.166),(.064,-.037),(.18,.016))
        yield .16, [(.17,.016),(.236,.027)]
        for x,y,r in ((.09,.55,.102),(.40,.547,.138),(.712,.437,.131),
                      (.966,.204,.144),(.946,-.046,.128),(.611,-.208,.107),
                      (.506,-.525,.134),(.252,-.377,.108)):
            u = np.linspace(0,1,19)
            root = np.array([.177,.023])
            curve = np.outer(1-u,root)+np.outer(u,[x,y])
            curve[:,0] -= .034*np.sin(np.pi*u)
            yield .003+r*(1-u)**1.65, curve


def field(code, resolution):
    """Smooth union in the XY plane. Sample the full front and back below."""
    wide = code==12
    dx = 1/resolution
    xs = np.arange(-1 if wide else -.5,1.001 if wide else .501,dx)
    ys = np.arange(-.60,.601,dx)
    zs = np.arange(-.20,.201,dx)
    height = np.full((len(xs),len(ys)),-1.,np.float32)
    for radius,path in strokes(code):
        X,Y = xs[:,None],ys[None,:]
        d = np.full_like(height,-1.)
        radii = np.broadcast_to(radius,(len(path),))
        for (x,y),(xx,yy),r,r1 in zip(path,path[1:],radii,radii[1:]):
            a,b = xx-x,yy-y
            # Work only inside this segment's support.
            sl = (slice(np.searchsorted(xs,min(x,xx)-.201),np.searchsorted(xs,max(x,xx)+.201)),
                  slice(np.searchsorted(ys,min(y,yy)-.201),np.searchsorted(ys,max(y,yy)+.201)))
            dx0,dy0 = X[sl[0],:]-x,Y[:,sl[1]]-y
            t = np.clip((dx0*a+dy0*b)/max(1e-10,a*a+b*b),0,1)
            q = (r+t*(r1-r))**2-(dx0-a*t)**2-(dy0-b*t)**2
            d[sl] = np.maximum(d[sl],q)
        k = .009 if wide else .003
        height = np.maximum(height,d)+.25*k*np.maximum(0,1-np.abs(height-d)/k)**2
    # Slightly irregular glassy reflections, preserving the silhouette.
    relief = 1+.131*np.sin(8*X+6.85*Y)+.051*np.cos(11*Y-5*X)
    z = zs[None,None,:].astype(np.float32)
    volume = (height*relief).astype(np.float32)[:,:,None]-z*z
    return volume,np.array((xs[0],ys[0],zs[0])),dx


def surface(volume, origin, step):
    """Surface nets with edge-interpolated vertices, and outward-facing quads."""
    positive = volume>=0
    dim = np.array(positive.shape)-1
    corners = np.array(list(product([0,1],repeat=3)))
    bit_count = np.zeros(dim,dtype=np.uint8)
    for corner in corners:
        bit_count += positive[tuple(slice(x,n+x) for x,n in zip(corner,dim))]
    cell = np.array(np.nonzero((bit_count>0)&(bit_count<8))).T
    lookup = np.full(dim,-1,np.int32)
    lookup[tuple(cell.T)] = np.arange(len(cell))
    verts = np.zeros(cell.shape,float)
    hits = np.zeros((len(cell),1),float)
    quads = []
    for axis in range(3):
        a,b,c = np.roll(np.eye(3,dtype=np.int32),-axis,axis=0)
        for corner in corners[corners[:,axis]==0]:
            start = cell+corner
            lo,hi = volume[tuple(start.T)],volume[tuple((start+a).T)]
            active = (lo>=0)!=(hi>=0)
            hits[active] += 1
            verts[active] += corner+np.outer(lo[active]/(lo[active]-hi[active]),a)
        shift = np.roll(positive,-1,axis)
        edges = np.array(np.nonzero(positive!=shift)).T
        face = np.stack([lookup[tuple((edges-off).T)] for off in (b+c,c,np.zeros(3,int),b)],axis=1)
        reverse = ~positive[tuple(edges.T)]
        face[reverse] = face[reverse,::-1]
        quads.append(face)
    return origin+step*(cell+verts/hits),np.vstack(quads)


def metal():
    mat = bpy.data.materials.new('Polished silver')
    mat.use_nodes = True
    p = mat.node_tree.nodes.get('Principled BSDF')
    p.inputs['Base Color'].default_value = (.86,.856,.925,1)
    p.inputs['Metallic'].default_value = 1
    p.inputs['Roughness'].default_value = .141
    return mat


def light_stage(scene):
    # Linear HDR studio dome. Long softboxes and gold cards are reflected
    # by every piece at the same angle irrespective of its atlas position.
    w,h=1536,768
    phi=(.5-(np.arange(w,dtype=np.float32)[None,:]+.5)/w)*(2*np.pi)
    theta=((np.arange(h,dtype=np.float32)[:,None]+.5)/h-.5)*np.pi
    x=np.cos(phi)*np.cos(theta)
    y=np.sin(phi)*np.cos(theta)
    z=np.sin(theta)
    def strip(t,c,b):
        return np.exp(-((t-c)/b)**2)
    a=y+.12*x-.27*z+.131*np.sin(3.55*x-.35*z)
    b=x-.19*y-.34*z
    g=.0008+.061*strip(a,.53,.37)
    g+=2.32*strip(a,.47,.119)+7.75*strip(a,.29,.038)
    g+=.94*strip(b,-.81,.115)+7.8*strip(b,-.535,.024)
    g+=.62*strip(a,-.632,.086)+4.4*strip(a,-.79,.031)
    g+=1.5*strip(b,.783,.064)+.40*strip(z+.28*y,.72,.073)
    g+=5.95*strip(z,-.83,.032)+.12*strip(z,-.97,.086)
    gold=(3.02*strip(b,.905,.066)+1.62*strip(a,-.46,.044)+
          1.81*strip(z-.274*x,-.5,.063)+1.42*strip(b,-.31,.029))
    rgba=np.ones((h,w,4),dtype=np.float32)
    for k,(white,warm) in enumerate(((.977,1.21),(.976,.86),(1.06,.004))):
        rgba[:,:,k]=g*white+gold*warm
    img=bpy.data.images.new('Seamless strip light studio',width=w,height=h,float_buffer=True)
    img.colorspace_settings.name='Non-Color'
    img.pixels.foreach_set(rgba.ravel())
    world=bpy.data.worlds.new('Alpha studio')
    scene.world=world
    world.use_nodes=True
    env=world.node_tree.nodes.new('ShaderNodeTexEnvironment')
    env.image=img
    bg=world.node_tree.nodes.get('Background')
    world.node_tree.links.new(env.outputs[0],bg.inputs['Color'])
    bg.inputs['Strength'].default_value=.92


def build(args):
    bpy.ops.wm.read_factory_settings(use_empty=True)
    scene=bpy.context.scene
    args.output.mkdir(parents=True,exist_ok=True)
    scene.render.engine='CYCLES'
    scene.cycles.device='CPU'
    scene.cycles.samples=args.samples
    scene.cycles.max_bounces=4
    scene.cycles.diffuse_bounces=0
    scene.cycles.use_denoising=False
    scene.cycles.use_adaptive_sampling=False
    scene.render.film_transparent=True
    scene.render.image_settings.file_format='PNG'
    scene.render.image_settings.color_mode='RGBA'
    scene.render.resolution_x=args.width
    scene.render.resolution_y=args.width*6//5
    scene.render.resolution_percentage=100
    scene.view_settings.view_transform='Khronos PBR Neutral'
    scene.view_settings.look='None'
    scene.view_settings.exposure=-.85
    cam=bpy.data.cameras.new('Orthographic plate')
    cam.type,cam.ortho_scale='ORTHO',4.8
    camera=bpy.data.objects.new('Camera',cam)
    camera.location=(2,2.4,8)
    scene.collection.objects.link(camera)
    scene.camera=camera
    light_stage(scene)
    chrome=metal()
    for code in (*range(11),12):
        verts,faces=surface(*field(code,args.grid))
        data=bpy.data.meshes.new('Alpha' if code==12 else 'Glyph %d'%code)
        data.from_pydata(verts.tolist(),[],faces.tolist())
        data.polygons.foreach_set('use_smooth',np.ones(len(faces),np.bool_))
        data.update()
        obj=bpy.data.objects.new(data.name,data)
        scene.collection.objects.link(obj)
        obj.location=(code%4+(.5 if code!=12 else 1),1.2*(3.5-code//4),0)
        obj.data.materials.append(chrome)
        smooth=obj.modifiers.new('Liquid edges','SMOOTH')
        smooth.factor=.85
        smooth.iterations=5
    scene.render.filepath=str(args.output/'atlas.png')
    if args.save_blend:
        bpy.ops.file.pack_all()
        bpy.ops.wm.save_as_mainfile(filepath=str(args.output/'release.blend'))
    bpy.ops.render.render(write_still=True)


if __name__=='__main__':
    p=argparse.ArgumentParser()
    p.add_argument('output',type=Path)
    p.add_argument('--width',type=int,default=1040)
    p.add_argument('--samples',type=int,default=20)
    p.add_argument('--grid',type=int,default=140)
    p.add_argument('--save-blend',action='store_true')
    build(p.parse_args(sys.argv[sys.argv.index('--')+1:]))
