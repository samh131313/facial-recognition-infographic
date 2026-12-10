"""Build Liquidity's optional 26.3 packs from the pinned client's decoded assets EPK.

Run on the build PC: python mc_263_packs.py decoded-assets.epk output-directory
The EPK is the decoded eag-inline-assets-br payload of the official client used by
mc_263_page.py. Generated game-art derivatives stay outside the public repository.
Reuses the existing pack builders; only modern paths, models and metadata differ.
Does not edit any client code, world, server or browser storage.
"""
from pathlib import Path
import ast, hashlib, importlib.util, io, json, sys, zipfile
from PIL import Image, ImageDraw

ASSET_SHA = '9153b78d4bc72344806ce3758227a2bacea2b7c10afba60c0aff8ce47e07e109'
TEX = {'cobblestone_mossy':'mossy_cobblestone','stonebrick':'stone_bricks',
 'stonebrick_mossy':'mossy_stone_bricks','stonebrick_cracked':'cracked_stone_bricks',
 'stonebrick_carved':'chiseled_stone_bricks','endframe_side':'end_portal_frame_side',
 'endframe_top':'end_portal_frame_top','endframe_eye':'end_portal_frame_eye',
 'rail_normal':'rail','rail_normal_turned':'rail_corner','web':'cobweb','mob_spawner':'spawner',
 'prismarine_rough':'prismarine','prismarine_dark':'dark_prismarine','sponge_wet':'wet_sponge',
 'sandstone_carved':'chiseled_sandstone','nether_brick':'nether_bricks',
 'dispenser_front_horizontal':'dispenser_front','itemframe_background':'item_frame',
 'fire_layer_0':'fire_0','fire_layer_1':'fire_1'}
MODEL = {'stonebrick_normal':'stone_bricks','stonebrick_mossy':'mossy_stone_bricks',
 'stonebrick_cracked':'cracked_stone_bricks','stonebrick_chiseled':'chiseled_stone_bricks',
 'prismarine_rough':'prismarine','prismarine_dark':'dark_prismarine','sponge_wet':'wet_sponge',
 'sandstone_chiseled':'chiseled_sandstone','nether_brick':'nether_bricks','mob_spawner_cage':'spawner'}
HIDE = ('stone granite polished_granite diorite polished_diorite andesite polished_andesite '
 'dirt coarse_dirt podzol grass_block mycelium gravel sand red_sand sandstone smooth_sandstone '
 'chiseled_sandstone red_sandstone smooth_red_sandstone chiseled_red_sandstone cobblestone '
 'netherrack end_stone soul_sand soul_soil clay terracotta deepslate cobbled_deepslate '
 'tuff calcite basalt smooth_basalt blackstone').split()

def load_legacy():
    p=Path(__file__).with_name('mc_extra_packs.py')
    spec=importlib.util.spec_from_file_location('liquidity_pack_helpers',p)
    m=importlib.util.module_from_spec(spec);spec.loader.exec_module(m)
    return m

def map_texture(ref):
    return 'block/'+TEX.get(ref[7:],ref[7:]) if ref.startswith('blocks/') else ref

def convert(files):
    out={}
    def walk(x):
        if isinstance(x,str):return map_texture(x)
        if isinstance(x,list):return [walk(v) for v in x]
        if isinstance(x,dict):return {k:walk(v) for k,v in x.items()}
        return x
    for key,value in files.items():
        if key.startswith('textures/blocks/'):
            tail=key[len('textures/blocks/'):];name,ext=tail.split('.',1)
            key='textures/block/'+TEX.get(name,name)+'.'+ext
        if key.startswith('models/block/'):
            name=key[len('models/block/'):-5];key='models/block/'+MODEL.get(name,name)+'.json'
        if key.endswith('.json'):value=json.dumps(walk(json.loads(value)),separators=(',',':')).encode()
        out[key]=value
    return out

def texture(a,name):
    def model(n,seen):
        if n in seen:return {}
        seen.add(n);d=json.loads(a['models/'+n+'.json']);t={}
        parent=d.get('parent','').removeprefix('minecraft:')
        if 'models/'+parent+'.json' in a:t.update(model(parent,seen))
        t.update(d.get('textures',{}));return t
    ts=model('block/'+name,set());v=ts.get('particle') or ts.get('all') or ts.get('side') or next(iter(ts.values()),'minecraft:block/stone')
    for _ in range(15):
        if not v.startswith('#'):break
        v=ts.get(v[1:],'minecraft:block/stone')
    return v.removeprefix('minecraft:')

def protect_item_models(files,a):
    """Keep inventory icons independent of modified placed-block models (modern items/ schema)."""
    changed={k[len('models/'):-5] for k in files if k.startswith('models/block/') and k in a}
    cloned={}
    def clone(ref):
        name=ref.removeprefix('minecraft:')
        if name not in changed:return ref
        dest='block/liquidity263_original/'+name[len('block/'):]
        key='models/'+dest+'.json'
        if key not in cloned:
            cloned[key]=b''
            d=json.loads(a['models/'+name+'.json'])
            if 'parent' in d:d['parent']=clone(d['parent'])
            cloned[key]=json.dumps(d,separators=(',',':')).encode()
        return 'minecraft:'+dest
    def walk(x):
        if isinstance(x,str):return clone(x)
        if isinstance(x,list):return [walk(v) for v in x]
        if isinstance(x,dict):return {k:walk(v) for k,v in x.items()}
        return x
    for k,v in a.items():
        if k.startswith('items/') and k.endswith('.json'):
            old=json.loads(v);new=walk(old)
            if new!=old:files[k]=json.dumps(new,separators=(',',':')).encode()
    files.update(cloned)

def xray(a,legacy,ores,outlines):
    # Reuse the existing 1.12 outline geometry and cull-face rules, with current blockstate model names.
    path=Path(__file__).parents[1]/'minecraft-packs/build_xray_pack.py'
    tree=ast.parse(path.read_text());nodes=[]
    for n in tree.body:
        if isinstance(n,ast.FunctionDef):nodes.append(n)
        elif isinstance(n,ast.Assign) and any(isinstance(t,ast.Name) and t.id in ('W','FRAME','DISPLAY') for t in n.targets):nodes.append(n)
    ns={'io':io,'json':json,'Image':Image,'ImageDraw':ImageDraw}
    exec(compile(ast.Module(body=nodes,type_ignores=[]),str(path),'exec'),ns)
    files={}
    def models(x):
        if isinstance(x,dict):
            for k,v in x.items():
                if k=='model' and isinstance(v,str):yield v.removeprefix('minecraft:')
                else:yield from models(v)
        elif isinstance(x,list):
            for v in x:yield from models(v)
    for block in HIDE:
        key='blockstates/'+block+'.json'
        if key not in a:continue
        for name in models(json.loads(a[key])):
            if not name.startswith('block/') or 'models/'+name+'.json' not in a:continue
            tex=texture(a,name[len('block/'):])
            fn=ns['hidden'] if outlines else ns['hidden_classic']
            d=fn(tex.removeprefix('block/'))
            files['models/'+name+'.json']=json.dumps(d).encode()
    for ore in ores:
        tex=texture(a,ore)
        files['models/block/'+ore+'.json']=json.dumps(ns['visible'](tex.removeprefix('block/'))).encode()
    if outlines:
        files['models/block/'+ns['FRAME']+'.json']=json.dumps(ns['frame_model']()).encode()
        files['textures/blocks/liquidity_xray_line.png']=legacy.png(Image.new('RGBA',(2,2),(180,180,180,255)))
    return convert(files)

def main(epk,output):
    raw=Path(epk).read_bytes()
    if hashlib.sha256(raw).hexdigest()!=ASSET_SHA:raise ValueError('Assets fingerprint does not match the pinned official client')
    old=load_legacy();all_assets=old.read_epk(raw)
    a={k[len('assets/minecraft/'):]:v for k,v in all_assets.items() if k.startswith('assets/minecraft/')}
    ver=json.loads(all_assets['version.json'])['pack_version'];assert (ver['resource_major'],ver['resource_minor'])==(97,1)
    virtual=dict(a)
    for k,v in a.items():
        if k.startswith('textures/block/'):virtual[k.replace('textures/block/','textures/blocks/',1)]=v
    for before,after in TEX.items():
        for ext in ('.png','.png.mcmeta'):
            if 'textures/block/'+after+ext in a:virtual['textures/blocks/'+before+ext]=a['textures/block/'+after+ext]
    for before,after in MODEL.items():
        if 'models/block/'+after+'.json' in a:virtual['models/block/'+before+'.json']=a['models/block/'+after+'.json']
    ores=sorted(k[len('models/block/'):-5] for k in a if k.startswith('models/block/') and k.endswith('_ore.json'))
    old.ORES={n:old.ORES.get(n.removeprefix('deepslate_').replace('nether_quartz_ore','quartz_ore'),(230,150,70)) for n in ores}
    old.ORE_ITEMS=tuple(ores)
    jobs=[('Liquidity-XRay-Outlines','X-Ray Outlines',lambda:xray(a,old,ores+['ancient_debris'],True),'OUTLINE',(35,35,35)),
          ('Liquidity-XRay-Classic','X-Ray Classic',lambda:xray(a,old,ores+['ancient_debris'],False),'CLASSIC',(35,35,35))]
    for name,title,desc,builder,label,color in old.PACKLIST:
        jobs.append((name,title,lambda fn=builder:convert(fn(virtual)),label,color))
    output=Path(output);output.mkdir(parents=True,exist_ok=True);manifest=[]
    for name,title,builder,label,color in jobs:
        files=builder()
        # Current split/double/copper chests use their own sheets; never apply an old 128px sheet to them.
        if name=='Liquidity-LootFinder':
            for k,v in a.items():
                if k.startswith('textures/entity/chest/') and k.endswith('.png'):
                    w,h=Image.open(io.BytesIO(v)).size;files[k]=old.png(old._sheet(w,h,old.LOOT['loot']))
        protect_item_models(files,a)
        # Drop obsolete destinations; generated model/texture names are explicitly namespaced by their prefix.
        for k in list(files):
            if k not in a and 'liquidity' not in k:del files[k]
        icon=Image.open(io.BytesIO(old.icon(label,color,False))).convert('RGBA')
        draw=ImageDraw.Draw(icon);draw.rectangle((31,0,63,12),fill=(30,120,220));draw.text((32,1),'26.3',fill='white')
        image=old.png(icon);base=name+'-26.3'
        contents={'pack.mcmeta':json.dumps({'pack':{'description':title+' — Liquidity 26.3','min_format':[97,1],'max_format':[97,1]}},ensure_ascii=True).encode(), 'pack.png':image}
        contents.update({'assets/minecraft/'+k:v for k,v in files.items()})
        with zipfile.ZipFile(output/(base+'.zip'),'w',zipfile.ZIP_DEFLATED) as z:
            for k,v in sorted(contents.items()):
                info=zipfile.ZipInfo(k,(2026,1,1,0,0,0));info.compress_type=zipfile.ZIP_DEFLATED;z.writestr(info,v)
        (output/(base+'.png')).write_bytes(image)
        manifest.append({'name':base,'title':title,'files':len(contents),'sha256':hashlib.sha256((output/(base+'.zip')).read_bytes()).hexdigest()})
        print(base,len(contents),'files')
    (output/'manifest.json').write_text(json.dumps(manifest,indent=2)+'\n')

if __name__=='__main__':main(*sys.argv[1:3])
