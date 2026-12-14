package com.opennote.app

import kotlin.math.*

data class ShapeContour(val points: List<InkPoint>, val hidden: Boolean = false)

/** Separate visible edges from the dashed, rear construction lines of a solid. */
fun ShapeSpec.threeDimensionalContours(page: PageSize = PageSize()): List<ShapeContour> {
    if (!kind.isThreeDimensional) return emptyList()
    val a=controls[0]; val b=controls[1]
    val l=min(a.x,b.x); val r=max(a.x,b.x); val t=min(a.y,b.y); val bottom=max(a.y,b.y)
    val cx=(a.x+b.x)*page.width/2; val cy=(a.y+b.y)*page.height/2
    fun p(x: Float,y: Float): InkPoint {
        val px=(l+(r-l)*x)*page.width; val py=(t+(bottom-t)*y)*page.height
        return InkPoint((cx+(px-cx)*cos(rotation)-(py-cy)*sin(rotation))/page.width,
            (cy+(px-cx)*sin(rotation)+(py-cy)*cos(rotation))/page.height)
    }
    fun arc(cy: Float,ry: Float,from: Double,sweep: Double,n: Int=36) = List(n+1) {
        val angle=from+sweep*it/n
        p(.5f+.5f*cos(angle).toFloat(),cy+ry*sin(angle).toFloat())
    }
    fun edge(vararg xy: Pair<Float,Float>)=ShapeContour(xy.map { p(it.first,it.second) })
    fun rear(vararg xy: Pair<Float,Float>)=edge(*xy).copy(hidden=true)
    val paths=when(kind) {
        ShapeKind.SPHERE -> listOf(ShapeContour(arc(.5f,.5f,0.0,2*PI,72)),
            ShapeContour(arc(.5f,.125f,0.0,PI)),ShapeContour(arc(.5f,.125f,PI,PI),true))
        ShapeKind.CONE -> listOf(ShapeContour(listOf(p(.5f,0f))+arc(.88f,.12f,0.0,PI)+p(.5f,0f)),
            ShapeContour(arc(.88f,.12f,PI,PI),true))
        ShapeKind.CYLINDER -> {
            val cap=cylinderCap(detail)
            listOf(ShapeContour(arc(cap,cap,0.0,2*PI,72)),
                edge(0f to cap,0f to 1f-cap),edge(1f to cap,1f to 1f-cap),
                ShapeContour(arc(1f-cap,cap,0.0,PI)),ShapeContour(arc(1f-cap,cap,PI,PI),true))
        }
        ShapeKind.HEMISPHERE -> listOf(ShapeContour(arc(.8f,.8f,PI,PI,48)+arc(.8f,.2f,0.0,PI).drop(1)),
            ShapeContour(arc(.8f,.2f,PI,PI),true))
        ShapeKind.CUBE -> listOf(edge(0f to .25f,.75f to .25f,.75f to 1f,0f to 1f,0f to .25f,.25f to 0f,1f to 0f,1f to .75f,.75f to 1f),
            edge(.75f to .25f,1f to 0f),rear(.25f to 0f,.25f to .75f,0f to 1f),rear(.25f to .75f,1f to .75f))
        ShapeKind.PYRAMID -> listOf(edge(.5f to 0f,0f to .8f,.6f to 1f,1f to .75f,.5f to 0f,.6f to 1f),
            rear(0f to .8f,.4f to .55f,1f to .75f),rear(.4f to .55f,.5f to 0f))
        ShapeKind.PRISM -> listOf(edge(0f to .35f,.55f to .35f,.275f to 1f,0f to .35f,.45f to 0f,1f to 0f,.55f to .35f),
            edge(1f to 0f,.725f to .65f,.275f to 1f),rear(.45f to 0f,.725f to .65f))
        else -> emptyList()
    }
    return if(show3dLines) paths else paths.filterNot { it.hidden }
}
