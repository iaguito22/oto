"""Cambia cada ConvInteger del modelo de pulsos por una Conv en coma flotante con los mismos enteros (exacta hasta 2^24)."""
import onnx,numpy as np,sys
from onnx import helper as h,numpy_helper as nh,TensorProto as T
src,dst=sys.argv[1:3]; m=onnx.load(src); g=m.graph; ini={i.name:i for i in g.initializer}; out=[];n=0
for d in g.node:
    if d.op_type!='ConvInteger': out.append(d); continue
    x,w=d.input[0],nh.to_array(ini[d.input[1]]).astype(np.int32); p=d.name
    if len(d.input)>3 and d.input[3]:
        z=nh.to_array(ini[d.input[3]]).astype(np.int32); assert z.size==1 or z.ndim==1; w=w-(z if z.size==1 else z.reshape(-1,1,1,1))
    wf=w.astype(np.float32); print(p,w.shape,'cota peor caso / 2^24 = %.2f'%(255*np.abs(w).reshape(w.shape[0],-1).sum(1).max()/2**24))
    g.initializer.append(nh.from_array(wf,p+'_wf'))
    out+= [h.make_node('Cast',[x],[p+'_xf'],name=p+'_castx',to=T.FLOAT)]; inp=p+'_xf'
    if len(d.input)>2 and d.input[2]:
        out+=[h.make_node('Cast',[d.input[2]],[p+'_zf'],name=p+'_castz',to=T.FLOAT),h.make_node('Sub',[inp,p+'_zf'],[p+'_xc'],name=p+'_sub')]; inp=p+'_xc'
    c=h.make_node('Conv',[inp,p+'_wf'],[p+'_of'],name=p+'_f'); c.attribute.extend(d.attribute)
    out+=[c,h.make_node('Cast',[p+'_of'],list(d.output),name=p+'_casto',to=T.INT32)]; n+=1
used={i for d in out for i in d.input}
keep=[i for i in g.initializer if i.name in used]; del g.initializer[:]; g.initializer.extend(keep); del g.node[:]; g.node.extend(out)
onnx.checker.check_model(m); onnx.save(m,dst); print(n,'convoluciones')
