"""Draws the scenes that ScreenShotsTest wrote to app/build/stage with the app's own shaders. Needs moderngl and EGL."""
import glob, os, numpy as np, moderngl
from PIL import Image
root = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'app')
ctx = moderngl.create_context(standalone=True, backend='egl')
read = lambda n: open(f'{root}/src/main/assets/{n}').read()
prog = ctx.program(vertex_shader=read('stage.vert'), fragment_shader=read('stage.frag'))
col = lambda c: tuple((int(c) >> s & 255) / 255 for s in (16, 8, 0))
for f in glob.glob(f'{root}/build/stage/*.bin'):
    d = open(f, 'rb').read()
    w, h, n, q, line, glow, back = np.frombuffer(d, '<i4', 7)
    x = np.frombuffer(d, '<f4', 25 + n * 9, 28); sq = np.frombuffer(d, '<u2', q * 4, 28 + 4 * (25 + n * 9)).astype(int)
    at, nor, gl, kind = np.split(x[25:], [n * 3, n * 6, n * 7]); at = at.reshape(-1, 3); nor = nor.reshape(-1, 3); kind = kind.reshape(-1, 2)
    v = np.concatenate([at[sq], nor[sq], gl[sq, None], np.tile([[0, 0], [1, 0], [1, 1], [0, 1]], (q, 1)), kind[sq] * [1, 255]], 1).astype('f4')
    i = (np.arange(q)[:, None] * 4 + np.array([0, 1, 2, 0, 2, 3])).astype('i4')
    fb = ctx.framebuffer([ctx.renderbuffer((w, h), 4, samples=4)], ctx.depth_renderbuffer((w, h), samples=4)); o = ctx.framebuffer([ctx.renderbuffer((w, h), 4)])
    fb.use(); fb.clear(*col(back), 1); ctx.enable(moderngl.DEPTH_TEST)
    prog['uView'].write(x[:16].tobytes()); prog['uTurn'].write(x[16:25].tobytes())
    prog['uSkin'].value = col(0xEDF2F7); prog['uLine'].value = col(line); prog['uGlow'].value = col(glow); prog['uDot'].value = 0.8
    ctx.vertex_array(prog, [(ctx.buffer(v.tobytes()), '3f 3f 1f 4f', 'aPos', 'aNormal', 'aGlow', 'aStill')], ctx.buffer(i.tobytes())).render()
    ctx.copy_framebuffer(o, fb)
    Image.frombytes('RGB', (int(w), int(h)), o.read(components=3)).transpose(Image.FLIP_TOP_BOTTOM).save(f[:-3] + 'png')
