package com.example.offlineocrdocx.ocr

import kotlin.math.*

object DbPostprocessor {
    data class Quad(val pts: FloatArray) // [x1,y1,x2,y2,x3,y3,x4,y4]

    fun extractQuads(prob: FloatArray, outH: Int, outW: Int, thresh: Float = 0.3f, minArea: Int = 50, unclipRatio: Float = 1.5f): List<Quad> {
        val visited = BooleanArray(outH * outW)
        val quads = mutableListOf<Quad>()
        val dirs = intArrayOf(1, -1, 0, 0)
        val diry = intArrayOf(0, 0, 1, -1)
        val ptsBuf = ArrayList<Int>(1024)
        for (y in 0 until outH) {
            for (x in 0 until outW) {
                val idx = y * outW + x
                if (visited[idx] || prob[idx] < thresh) continue
                visited[idx] = true
                val qx = ArrayDeque<Int>()
                val qy = ArrayDeque<Int>()
                qx.add(x); qy.add(y)
                ptsBuf.clear()
                while (qx.isNotEmpty()) {
                    val cx = qx.removeFirst(); val cy = qy.removeFirst()
                    ptsBuf.add(cx); ptsBuf.add(cy)
                    for (k in 0 until 4) {
                        val nx = cx + dirs[k]
                        val ny = cy + diry[k]
                        if (nx in 0 until outW && ny in 0 until outH) {
                            val nidx = ny * outW + nx
                            if (!visited[nidx] && prob[nidx] >= thresh) {
                                visited[nidx] = true
                                qx.add(nx); qy.add(ny)
                            }
                        }
                    }
                }
                val npts = ptsBuf.size / 2
                if (npts < minArea) continue
                // Compute extreme points using sums/diffs to approximate oriented rectangle
                var minSum = Int.MAX_VALUE; var maxSum = Int.MIN_VALUE
                var minDiff = Int.MAX_VALUE; var maxDiff = Int.MIN_VALUE
                var p0x=0; var p0y=0; var p1x=0; var p1y=0; var p2x=0; var p2y=0; var p3x=0; var p3y=0
                for (i in 0 until npts) {
                    val px = ptsBuf[2*i]; val py = ptsBuf[2*i+1]
                    val s = px + py
                    val d = px - py
                    if (s < minSum) { minSum = s; p0x = px; p0y = py }   // top-left approx
                    if (s > maxSum) { maxSum = s; p2x = px; p2y = py }   // bottom-right approx
                    if (d < minDiff) { minDiff = d; p1x = px; p1y = py } // top-right approx
                    if (d > maxDiff) { maxDiff = d; p3x = px; p3y = py } // bottom-left approx
                }
                // Unclip: expand from center
                val cx = (p0x + p1x + p2x + p3x) / 4f
                val cy = (p0y + p1y + p2y + p3y) / 4f
                fun unclip(ax:Int, ay:Int): Pair<Float,Float> {
                    val vx = ax - cx; val vy = ay - cy
                    return Pair(cx + vx * unclipRatio, cy + vy * unclipRatio)
                }
                val (u0x,u0y) = unclip(p0x,p0y)
                val (u1x,u1y) = unclip(p1x,p1y)
                val (u2x,u2y) = unclip(p2x,p2y)
                val (u3x,u3y) = unclip(p3x,p3y)
                quads.add(Quad(floatArrayOf(u0x,u0y, u1x,u1y, u2x,u2y, u3x,u3y)))
            }
        }
        return quads
    }
}
