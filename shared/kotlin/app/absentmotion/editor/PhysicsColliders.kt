package app.absentmotion.editor

import app.absentmotion.model.*
import app.absentmotion.physics.*
import kotlin.math.*

private val nativePhysicsPresets=setOf(".plus",".arrow",".teardrop",".multifoil")

private fun nativePresetContours(layer:Layer,sx:Double,sy:Double):List<Contour> {
    val svg=try { ShapeOutlines.svg(layer,rounded=true) } catch (_:LinkageError) { null } catch (_:IllegalArgumentException) { null }
    if(svg.isNullOrEmpty() || svg.length>200_000) return emptyList()
    return parseSvgPath(svg).map { c ->
        if(!c.closed || c.knots.size<3) return@map c
        val first=c.knots.first();val last=c.knots.last()
        if(hypot((first.p.x-last.p.x)*sx,(first.p.y-last.p.y)*sy)>=0.0001) return@map c
        c.copy(knots=listOf(first.copy(inHandle=last.inHandle ?: first.inHandle))+c.knots.subList(1,c.knots.lastIndex))
    }.withHoles()
}

internal fun outlinePoints(layer: Layer, timeMs: Int, fps: Int): List<Pt>? =
    collisionContours(layer, 1.0, 1.0, 2, timeMs, fps)?.first?.flatMap { it.points }?.map { Pt(it.x.toFloat(), it.y.toFloat()) }

internal fun collisionContours(layer:Layer, sx:Double, sy:Double, precision:Int, timeMs:Int=0, fps:Int=30, outline:List<Contour>?=null, depth:Int=0): Pair<List<PhysicsContour>,Boolean>? {
    val budget=128*precision.coerceIn(1,4)
    fun point(x:Double,y:Double)=PVertex(x*sx,y*sy)
    fun rect(x:Double,y:Double)=listOf(point(-x,-y),point(x,-y),point(x,y),point(-x,y))
    fun value(name:String,default:Double)=layer.prop(name)?.firstOrNull()?.toDouble() ?: default
    val size=layer.prop("size")
    val w=abs(size?.getOrNull(0)?.toDouble() ?: 100.0)
    val h=abs(size?.getOrNull(1)?.toDouble() ?: 100.0)
    fun radial(n:Int,coords:(Int,Double)->Pair<Double,Double>,offset:Double=0.0) = (0 until n).map { i ->
        val a=Math.toRadians(90+offset+i*360.0/n)
        val (x,y)=coords(i,a);point(x,y)
    }
    fun cap(x:Double,y:Double,r:Double)=PhysicsContour(radial(8,{ _,a -> x+r*cos(a) to y+r*sin(a) }))
    fun stroke(points:List<Pt>,radius:Double,hole:Boolean=false):List<PhysicsContour> {
        if(points.size>budget || !radius.isFinite() || radius<=0) return emptyList()
        val caps=points.map { cap(it.x.toDouble(),it.y.toDouble(),radius).copy(hole=hole) }
        return caps+points.zipWithNext().mapNotNull { (a,b) ->
            val d=b-a;val len=d.length.toDouble()
            if(len<1e-7) null else {
                val nx=-d.y/len*radius;val ny=d.x/len*radius
                PhysicsContour(listOf(point(a.x+nx,a.y+ny),point(a.x-nx,a.y-ny),point(b.x-nx,b.y-ny),point(b.x+nx,b.y+ny)),hole)
            }
        }
    }
    if(!outline.isNullOrEmpty()) {
        val synthetic = layer.copy(node=layer.node.copy(name="shape")).withContours(outline)
        return collisionContours(synthetic,sx,sy,precision,timeMs,fps,depth=depth)
    }
    if(layer.kind=="embedScene") {
        val inner=layer.nested ?: return null
        fun fallback()=listOf(PhysicsContour(rect(inner.width/2.0,inner.height/2.0))) to true
        if(depth>=4 || inner.layers.size>128) return fallback()
        val at=layer.nestedTime(timeMs.toDouble(),fps).ms.toInt()
        val merged=mutableListOf<PhysicsContour>();var approximate=false
        for(child in inner.layers) {
            if(child.hidden || !child.activeAt(at) || child.kind !in setOf("shape","text","drawing","embedScene")) continue
            val place=inner.place(child,at);val evaluated=child.at(at,inner.fps)
            if(evaluated.tilt.any { it!=0f } || evaluated.skew.any { it!=0f }) return fallback()
            val local=collisionContours(evaluated,place.sx.toDouble(),place.sy.toDouble(),precision,at,inner.fps,depth=depth+1) ?: return fallback()
            val a=Math.toRadians(place.rot.toDouble());val c=cos(a);val s=sin(a)
            val cooked=physicsMesh(local.first,precision) ?: return fallback()
            for(part in cooked.parts) merged+=PhysicsContour(part.map { v ->
                val x=v.x-place.px*place.sx;val y=v.y-place.py*place.sy
                point(place.x-inner.width/2.0+x*c-y*s,place.y-inner.height/2.0+x*s+y*c)
            })
            approximate=approximate || local.second || cooked.fallback
            if(merged.size>budget) return fallback()
        }
        return if(merged.isEmpty()) null else merged to approximate
    }
    if(layer.kind=="drawing") {
        val strokes=layer.strokes
        if(strokes.isEmpty()) return null
        var approximate=false
        val all=strokes.flatMapIndexed { index,s ->
            val ps=s.points.map { Pt(it.x,it.y) }
            if((s.area || s.tool==DrawTool.Fill) && ps.size>=3) listOf(PhysicsContour(ps.map { point(it.x.toDouble(),it.y.toDouble()) },s.tool==DrawTool.Eraser))
            else {
                val hole=s.tool==DrawTool.Eraser
                if(hole && index<strokes.lastIndex) approximate=true
                val rings=s.points.map { v -> cap(v.x.toDouble(),v.y.toDouble(),s.radius(v.pressure).toDouble()).copy(hole=hole) }
                rings+s.points.zipWithNext().mapNotNull { (a,b) ->
                    val dx=(b.x-a.x).toDouble();val dy=(b.y-a.y).toDouble();val length=hypot(dx,dy)
                    if(length<1e-8) null else {
                        val nx=-dy/length;val ny=dx/length;val ra=s.radius(a.pressure);val rb=s.radius(b.pressure)
                        PhysicsContour(listOf(point(a.x+nx*ra,a.y+ny*ra),point(a.x-nx*ra,a.y-ny*ra),point(b.x-nx*rb,b.y-ny*rb),point(b.x+nx*rb,b.y+ny*rb)),hole)
                    }
                }
            }
        }
        if(all.isNotEmpty()) return all to approximate
        val ps=strokes.flatMap { it.points }
        if(ps.isEmpty()) return null
        val half=strokes.maxOf { it.width }/2
        val l=ps.minOf { it.x }-half;val t=ps.minOf { it.y }-half;val r=ps.maxOf { it.x }+half;val b=ps.maxOf { it.y }+half
        return listOf(PhysicsContour(listOf(point(l.toDouble(),t.toDouble()),point(r.toDouble(),t.toDouble()),point(r.toDouble(),b.toDouble()),point(l.toDouble(),b.toDouble())))) to true
    }
    if(layer.kind=="text") {
        if(layer.content.isBlank()) return null
        return listOf(PhysicsContour(rect(layer.wrapWidth/2.0,(layer.textSize*1.25*layer.content.lines().size)/2))) to true
    }
    if(layer.kind!="shape") return null
    val raw=if(layer.shape in nativePhysicsPresets) nativePresetContours(layer,sx,sy) else layer.contours.orEmpty()
    if(raw.isNotEmpty()) {
        var fallback=false
        val result=raw.flatMap { c ->
            if(c.knots.isEmpty()) return@flatMap emptyList()
            val ps=mutableListOf(c.knots.first().p)
            for(i in 0 until (if(c.closed)c.knots.size else c.knots.size-1)) {
                val a=c.knots[i];val b=c.knots[(i+1)%c.knots.size]
                val p1=a.outHandle ?: a.p;val p2=b.inHandle ?: b.p
                val tolerance=2.0/precision
                fun flatten(p:Pt,q:Pt,r:Pt,t:Pt,depth:Int) {
                    if(ps.size>budget*2) return
                    val dx=(t.x-p.x)*sx;val dy=(t.y-p.y)*sy;val len=hypot(dx,dy)
                    fun deviation(v:Pt):Double {
                        val x=(v.x-p.x)*sx;val y=(v.y-p.y)*sy
                        if(len<1e-9) return hypot(x,y)
                        val u=((x*dx+y*dy)/(len*len)).coerceIn(0.0,1.0)
                        return hypot(x-u*dx,y-u*dy)
                    }
                    if(max(deviation(q),deviation(r))<=tolerance) { ps+=t;return }
                    if(depth>=10) { fallback=true;return }
                    val pq=(p+q)*0.5f;val qr=(q+r)*0.5f;val rt=(r+t)*0.5f
                    val l=(pq+qr)*0.5f;val rr=(qr+rt)*0.5f;val m=(l+rr)*0.5f
                    flatten(p,pq,l,m,depth+1);flatten(m,rr,rt,t,depth+1)
                }
                flatten(a.p,p1,p2,b.p,0)
                if(ps.size>budget*2) {fallback=true;break}
            }
            if(fallback) listOf(PhysicsContour(c.knots.flatMap { listOfNotNull(it.p,it.inHandle,it.outHandle) }.map { point(it.x.toDouble(),it.y.toDouble()) },c.exclude))
            else if(c.closed) listOf(PhysicsContour(ps.dropLast(1).map { point(it.x.toDouble(),it.y.toDouble()) },c.exclude))
            else if(layer.stroke.enabled) stroke(ps,layer.stroke.width/2.0,c.exclude) else emptyList()
        }
        if(result.isEmpty()) return null
        if(fallback) {
            val all=result.flatMap { it.points };if(all.isEmpty())return null
            val l=all.minOf { it.x };val r=all.maxOf { it.x };val t=all.minOf { it.y };val b=all.maxOf { it.y }
            return listOf(PhysicsContour(listOf(PVertex(l,t),PVertex(r,t),PVertex(r,b),PVertex(l,b)))) to true
        }
        return result to false
    }
    val offset=value("offsetAngle",0.0)
    val points=when(layer.shape) {
        ".circle" -> radial(12*precision,{_,a->w*cos(a) to -h*sin(a)})
        ".poly",".star" -> {
            val star=layer.shape==".star";val n=value(if(star)"pointCount" else "sideCount",if(star)5.0 else 6.0).toInt()
            if(n !in 3..budget/2) return null
            val outer=value(if(star)"outerRadius" else "radius",100.0);val inner=value("innerRadius",50.0)
            radial(if(star)n*2 else n,{ i,a->val r=if(star && i%2==1)inner else outer;r*cos(a) to -r*sin(a)},offset)
        }
        ".triangle",".quad",".penta" -> {
            val defaults=when(layer.shape) {".triangle"->listOf(-100 to 100,0 to -100,100 to 100);".quad"->listOf(-100 to -100,50 to -100,100 to 100,-100 to 100);else->listOf(-100 to -100,0 to -100,0 to 0,100 to 100,-100 to 100)}
            defaults.mapIndexed { i,(x,y)-> val p=layer.prop("p${i+1}");point(p?.getOrNull(0)?.toDouble() ?: x.toDouble(),p?.getOrNull(1)?.toDouble() ?: y.toDouble()) }
        }
        else -> rect(w,h)
    }
    return listOf(PhysicsContour(points)) to (layer.shape !in setOf(".rect",".circle",".poly",".star",".triangle",".quad",".penta"))
}
