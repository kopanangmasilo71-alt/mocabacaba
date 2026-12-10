package com.masilo.morabarabacollection;

import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.opengl.Matrix;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.List;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/** Shared lit, depth-buffered mesh renderer used as the basis of the 3D game migration. */
final class ThreeDSceneRenderer implements GLSurfaceView.Renderer {
    private static final String VERTEX_SHADER =
            "uniform mat4 uMvp; uniform mat4 uModel;" +
            "attribute vec3 aPosition; attribute vec3 aNormal; attribute vec4 aColor;" +
            "varying vec3 vNormal; varying vec4 vColor; varying float vDepth;" +
            "void main(){ vec4 p=uModel*vec4(aPosition,1.0); gl_Position=uMvp*vec4(aPosition,1.0);" +
            "vNormal=mat3(uModel)*aNormal; vColor=aColor; vDepth=p.z; }";
    private static final String FRAGMENT_SHADER =
            "precision mediump float; varying vec3 vNormal; varying vec4 vColor; varying float vDepth;" +
            "void main(){ vec3 n=normalize(vNormal); vec3 l=normalize(vec3(-0.45,0.9,0.5));" +
            "float d=max(dot(n,l),0.0); float rim=pow(1.0-max(dot(n,vec3(0.0,0.0,1.0)),0.0),2.0);" +
            "float light=0.34+0.66*d+0.10*rim; gl_FragColor=vec4(vColor.rgb*light,vColor.a); }";

    private final float[] view = new float[16], projection = new float[16], vp = new float[16];
    private final float[] modelScratch = new float[16], mvpScratch = new float[16];
    private final List<DrawItem> boardItems = new ArrayList<>();
    private final List<DrawItem> environmentItems = new ArrayList<>();
    private final java.util.Map<Integer, DrawItem> sphereMeshes = new java.util.HashMap<>();
    private final java.util.Map<Integer, DrawItem> cylinderMeshes = new java.util.HashMap<>();
    private final java.util.Map<Integer, DrawItem> iconMeshes = new java.util.HashMap<>();
    private final java.util.Map<Integer, DrawItem> ringMeshes = new java.util.HashMap<>();
    private volatile float[] nodes = new float[0], pieces = new float[0];
    private volatile float[] pieceHeights = new float[0], pieceScales = new float[0];
    private volatile int[][] edges = new int[0][0];
    private volatile int[] nodeStates = new int[0];
    private volatile int[] owners = new int[0], pieceKinds = new int[0], pieceColors = new int[0];
    private volatile int[] pieceIcons = new int[0], pieceStates = new int[0];
    private int program, positionLoc, normalLoc, colorLoc, mvpLoc, modelLoc;
    private int width = 1, height = 1;
    private float cameraYaw = -12f;
    private float cameraHeight = 5.2f;
    private float cameraDistance = 8.2f;
    private float defaultCameraDistance = 8.2f;
    private int sceneTheme;

    ThreeDSceneRenderer() { }

    synchronized void setTheme(int theme) {
        int normalized=Math.max(0,Math.min(4,theme));
        if(sceneTheme==normalized)return;
        sceneTheme=normalized;
        rebuildMeshes();
    }

    synchronized void setScene(float[] nodeXZ, int[][] connections, int[] nodeFlags, float[] pieceXZ,
                               float[] heights, float[] scales, int[] pieceOwners, int[] kinds, int[] colors,
                               int[] icons, int[] states) {
        float[] nextNodes = nodeXZ == null ? new float[0] : nodeXZ.clone();
        int[][] nextEdges;
        if (connections == null) nextEdges = new int[0][0];
        else {
            nextEdges = new int[connections.length][];
            for (int i = 0; i < connections.length; i++) nextEdges[i] = connections[i].clone();
        }
        boolean topologyChanged = !java.util.Arrays.equals(nodes, nextNodes)
                || !java.util.Arrays.deepEquals(edges, nextEdges);
        nodes = nextNodes;
        edges = nextEdges;
        nodeStates = nodeFlags == null ? new int[0] : nodeFlags.clone();
        pieces = pieceXZ == null ? new float[0] : pieceXZ.clone();
        pieceHeights=heights==null?new float[0]:heights.clone();
        pieceScales=scales==null?new float[0]:scales.clone();
        owners = pieceOwners == null ? new int[0] : pieceOwners.clone();
        pieceKinds = kinds == null ? new int[0] : kinds.clone();
        pieceColors = colors == null ? new int[0] : colors.clone();
        pieceIcons = icons == null ? new int[0] : icons.clone();
        pieceStates = states == null ? new int[0] : states.clone();
        if (topologyChanged) rebuildMeshes();
    }

    @Override public void onSurfaceCreated(GL10 unused, EGLConfig config) {
        // Full 3D stage deliberately replaces the legacy 2D backdrop below it.
        GLES20.glClearColor(0.035f, 0.075f, 0.080f, 1f);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
        GLES20.glEnable(GLES20.GL_CULL_FACE);
        GLES20.glCullFace(GLES20.GL_BACK);
        program = linkProgram(VERTEX_SHADER, FRAGMENT_SHADER);
        positionLoc = GLES20.glGetAttribLocation(program, "aPosition");
        normalLoc = GLES20.glGetAttribLocation(program, "aNormal");
        colorLoc = GLES20.glGetAttribLocation(program, "aColor");
        mvpLoc = GLES20.glGetUniformLocation(program, "uMvp");
        modelLoc = GLES20.glGetUniformLocation(program, "uModel");
        rebuildMeshes();
    }

    @Override public synchronized void onSurfaceChanged(GL10 unused, int w, int h) {
        width = Math.max(1, w); height = Math.max(1, h);
        GLES20.glViewport(0, 0, width, height);
        float aspect=width/(float)height;
        float fovY=aspect<1f?48f:38f;
        Matrix.perspectiveM(projection, 0, fovY, aspect, 0.1f, 40f);
        defaultCameraDistance=Math.max(8.2f,2.85f/(float)(Math.tan(Math.toRadians(fovY*0.5f))*aspect));
        cameraDistance=defaultCameraDistance;
        cameraHeight=cameraDistance*0.62f;
        updateCamera();
    }

    synchronized void orbitCamera(float dx, float dy) {
        cameraYaw = (cameraYaw + dx * 0.35f) % 360f;
        cameraHeight = Math.max(3.2f, Math.min(cameraDistance*1.15f, cameraHeight - dy * 0.018f));
        updateCamera();
    }

    synchronized void zoomCamera(float spanDelta) {
        cameraDistance=Math.max(6f,Math.min(defaultCameraDistance*1.8f,cameraDistance-spanDelta*0.018f));
        cameraHeight=cameraDistance*0.62f;
        updateCamera();
    }

    synchronized boolean project(float x, float y, float z, float[] screenPoint) {
        if (screenPoint == null || screenPoint.length < 2 || width <= 0 || height <= 0) return false;
        float[] model=new float[16], clip=new float[4];
        Matrix.setIdentityM(model,0);
        Matrix.rotateM(model,0,cameraYaw,0f,1f,0f);
        float[] point={x,y,z,1f}, rotated=new float[4];
        Matrix.multiplyMV(rotated,0,model,0,point,0);
        Matrix.multiplyMV(clip,0,vp,0,rotated,0);
        if (clip[3] <= 0.01f) return false;
        float nx=clip[0]/clip[3], ny=clip[1]/clip[3];
        screenPoint[0]=(nx*0.5f+0.5f)*width;
        screenPoint[1]=(0.5f-ny*0.5f)*height;
        return nx >= -1.2f && nx <= 1.2f && ny >= -1.2f && ny <= 1.2f;
    }

    private void updateCamera() {
        double yaw = Math.toRadians(cameraYaw);
        float distance = 8.2f;
        Matrix.setLookAtM(view, 0,
                (float) Math.sin(yaw) * distance, cameraHeight, (float) Math.cos(yaw) * distance,
                0f, 0f, 0f, 0f, 1f, 0f);
        Matrix.multiplyMM(vp, 0, projection, 0, view, 0);
    }

    @Override public void onDrawFrame(GL10 unused) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);
        GLES20.glUseProgram(program);
        synchronized (this) {
            Matrix.multiplyMM(vp, 0, projection, 0, view, 0);
            for (DrawItem item : environmentItems) draw(item, 0f);
            for (DrawItem item : boardItems) draw(item, 0f);
            float[] currentNodes = nodes;
            int[] currentNodeFlags=nodeStates;
            for (int i = 0, n=0; i + 1 < currentNodes.length; i += 2, n++) {
                if(Float.isNaN(currentNodes[i])||Float.isNaN(currentNodes[i+1]))continue;
                boolean target=n<currentNodeFlags.length && currentNodeFlags[n]!=0;
                draw(unitSphere(target?0xFFFFD36A:0xFFB88A52), currentNodes[i], 0.035f, currentNodes[i + 1], 0.075f);
                if(target) draw(ringMesh(0xD9FFCC55),currentNodes[i],0.01f,currentNodes[i+1],0.145f,0.024f,0.145f);
            }
            float[] currentPieces = pieces;
            int[] currentOwners = owners, kinds = pieceKinds, accents = pieceColors;
            int[] icons=pieceIcons, states=pieceStates;
            float[] elevations=pieceHeights,scales=pieceScales;
            for (int i = 0, p = 0; i + 1 < currentPieces.length; i += 2, p++) {
                float x=currentPieces[i], z=currentPieces[i+1];
                float lift=p<elevations.length?elevations[p]:0f, scale=p<scales.length?scales[p]:1f;
                int fallbackColor = p < currentOwners.length && currentOwners[p] != 0 ? 0xFFE9E5D9 : 0xFFB96C3A;
                int color=p<accents.length?accents[p]:fallbackColor;
                int kind=p<kinds.length?kinds[p]:0, accent=color;
                int icon=p<icons.length?icons[p]:0, state=p<states.length?states[p]:0;
                draw(unitSphere(0x44000000),x,lift+0.012f,z,0.31f*scale,0.018f*scale,0.27f*scale);
                if(kind==1) drawRabbit(x,z,accent,scale,lift);
                else if(kind>=2) drawDog(x,z,accent,kind-2,scale,lift);
                else drawToken(x,z,color,icon,scale,lift);
                if((state&1)!=0) draw(ringMesh(0xFFFFD45E),x,lift+0.05f,z,0.34f*scale,0.035f*scale,0.34f*scale);
                else if((state&2)!=0) draw(ringMesh(0xFF62D8B5),x,lift+0.05f,z,0.34f*scale,0.035f*scale,0.34f*scale);
            }
        }
    }

    private void rebuildMeshes() {
        int ground,base,top,seam,trim,line;
        switch(sceneTheme) {
            case 1: ground=0xFF1C2A30;base=0xFF32444A;top=0xFF73847D;seam=0xFF536760;trim=0xFFC5B99F;line=0xFFD0D8C8;break;
            case 2: ground=0xFF10291F;base=0xFF35452D;top=0xFF637A45;seam=0xFF4B6036;trim=0xFFB6A56B;line=0xFFE3D39B;break;
            case 3: ground=0xFF101425;base=0xFF291E3C;top=0xFF49395F;seam=0xFF35294A;trim=0xFFA986D3;line=0xFFD5B7FF;break;
            case 4: ground=0xFF201B19;base=0xFF3B2923;top=0xFF76503B;seam=0xFF573A2C;trim=0xFFD09359;line=0xFFEBC18C;break;
            default: ground=0xFF172C2D;base=0xFF583B2D;top=0xFF947052;seam=0xFF76563F;trim=0xFFB58A5D;line=0xFFC9A775;break;
        }
        environmentItems.clear();
        // A continuous 3D ground plane replaces the old flat bitmap scenery.
        environmentItems.add(box(0f, -0.52f, 0f, 28f, 0.06f, 28f, ground));
        environmentItems.add(box(0f, -0.43f, 0f, 2.82f, 0.03f, 2.82f, lighten(ground,1.18f)));
        boardItems.clear();
        boardItems.add(box(0f, -0.20f, 0f, 2.5f, 0.20f, 2.5f, base));
        boardItems.add(box(0f, -0.055f, 0f, 2.36f, 0.055f, 2.36f, top));
        // Shallow inlaid timber seams and raised perimeter rails give the surface
        // scale and material character while remaining subtle beneath the play lines.
        for (int row=-2; row<=2; row++) {
            float z=row*0.72f;
            boardItems.add(box(0f,0.004f,z,2.31f,0.003f,0.006f,seam));
        }
        boardItems.add(box(0f,0.014f,-2.30f,2.30f,0.014f,0.035f,trim));
        boardItems.add(box(0f,0.014f,2.30f,2.30f,0.014f,0.035f,trim));
        boardItems.add(box(-2.30f,0.014f,0f,0.035f,0.014f,2.30f,trim));
        boardItems.add(box(2.30f,0.014f,0f,0.035f,0.014f,2.30f,trim));
        float[] n = nodes;
        int[][] e = edges;
        for (int[] edge : e) {
            if (edge == null || edge.length < 2) continue;
            int a = edge[0] * 2, b = edge[1] * 2;
            if (a < 0 || b < 0 || a + 1 >= n.length || b + 1 >= n.length) continue;
            if(Float.isNaN(n[a])||Float.isNaN(n[a+1])||Float.isNaN(n[b])||Float.isNaN(n[b+1]))continue;
            boardItems.add(cylinderBetween(n[a], 0.025f, n[a + 1], n[b], 0.025f, n[b + 1], 0.035f, line));
        }
    }

    private void drawToken(float x,float z,int color,int icon,float scale,float lift) {
        // Lathed pedestal, narrow stem and a relief emblem form a coherent pawn.
        drawPieceMesh(cylinderMesh(darken(color)),x,z,lift,scale,0f,0.075f,0f,0.24f,0.15f,0.24f);
        drawPieceMesh(cylinderMesh(color),x,z,lift,scale,0f,0.18f,0f,0.135f,0.12f,0.135f);
        drawPieceMesh(cylinderMesh(lighten(color,1.08f)),x,z,lift,scale,0f,0.285f,0f,0.20f,0.055f,0.20f);
        drawPieceEllipsoid(lighten(color,1.16f),x,z,lift,scale,0f,0.34f,0f,0.145f,0.065f,0.145f);
        drawPieceMesh(iconMesh(icon,0xFFFFE7A0),x,z,lift,scale,0f,0.407f,0f,1f,1f,1f);
    }

    private void drawRabbit(float x,float z,int teamAccent,float scale,float lift) {
        int coat=0xFFF1E9D8, shadowCoat=0xFFD7CDBD, pink=0xFFE99A9D, eye=0xFF251A17;
        drawPieceEllipsoid(shadowCoat,x,z,lift,scale,0f,0.18f,0f,0.17f,0.19f,0.15f);
        drawPieceEllipsoid(coat,x,z,lift,scale,0f,0.43f,0f,0.22f,0.21f,0.19f);
        // One upright ear and one relaxed side-folded ear make the rabbit profile
        // unmistakable from the camera's elevated board angle.
        drawPieceEllipsoid(coat,x,z,lift,scale,-0.095f,0.73f,0f,0.072f,0.25f,0.06f);
        drawPieceEllipsoid(pink,x,z,lift,scale,-0.095f,0.73f,0.052f,0.035f,0.19f,0.018f);
        drawPieceEllipsoid(coat,x,z,lift,scale,0.19f,0.62f,0f,0.19f,0.075f,0.06f);
        drawPieceEllipsoid(pink,x,z,lift,scale,0.19f,0.62f,0.052f,0.13f,0.035f,0.018f);
        drawPieceEllipsoid(coat,x,z,lift,scale,0.19f,0.17f,-0.12f,0.085f,0.085f,0.085f);
        drawPieceEllipsoid(eye,x,z,lift,scale,-0.085f,0.47f,0.176f,0.026f,0.032f,0.018f);
        drawPieceEllipsoid(eye,x,z,lift,scale,0.085f,0.47f,0.176f,0.026f,0.032f,0.018f);
        drawPieceEllipsoid(pink,x,z,lift,scale,0f,0.375f,0.197f,0.032f,0.024f,0.023f);
        drawPieceEllipsoid(teamAccent,x,z,lift,scale,0f,0.25f,0.13f,0.075f,0.035f,0.045f);
    }

    private void drawDog(float x,float z,int collarColor,int variant,float scale,float lift) {
        int[] coats={0xFF9C5B32,0xFF4E4643,0xFFC58B4D,0xFFE2C99D};
        int coat=coats[Math.floorMod(variant,coats.length)];
        int muzzle=variant==1?0xFFBDB8B1:0xFFD9B88C, innerEar=0xFFC98779, eye=0xFF201814;
        drawPieceEllipsoid(coat,x,z,lift,scale,0f,0.17f,0f,0.18f,0.17f,0.15f);
        drawPieceMesh(cylinderMesh(collarColor),x,z,lift,scale,0f,0.28f,0f,0.185f,0.045f,0.17f);
        drawPieceEllipsoid(coat,x,z,lift,scale,0f,0.45f,0f,0.22f,0.20f,0.19f);
        float earY=variant==1?0.48f:0.39f;
        float earHeight=variant==2?0.105f:variant==1?0.20f:0.16f;
        float earWidth=variant==3?0.12f:0.09f;
        drawPieceEllipsoid(coat,x,z,lift,scale,-0.22f,earY,-0.005f,earWidth,earHeight,0.075f);
        drawPieceEllipsoid(innerEar,x,z,lift,scale,-0.22f,earY,0.063f,earWidth*0.48f,earHeight*0.68f,0.018f);
        drawPieceEllipsoid(coat,x,z,lift,scale,0.22f,variant==3?0.45f:earY,-0.005f,earWidth,earHeight,0.075f);
        drawPieceEllipsoid(innerEar,x,z,lift,scale,0.22f,variant==3?0.45f:earY,0.063f,earWidth*0.48f,earHeight*0.68f,0.018f);
        drawPieceEllipsoid(muzzle,x,z,lift,scale,0f,0.36f,0.17f,0.13f,0.085f,0.075f);
        if(variant==1) drawPieceEllipsoid(0xFF302824,x,z,lift,scale,-0.086f,0.48f,0.18f,0.058f,0.063f,0.024f);
        drawPieceEllipsoid(eye,x,z,lift,scale,-0.085f,0.48f,0.205f,0.021f,0.026f,0.017f);
        drawPieceEllipsoid(eye,x,z,lift,scale,0.085f,0.48f,0.205f,0.021f,0.026f,0.017f);
        drawPieceEllipsoid(0xFF181311,x,z,lift,scale,0f,0.40f,0.24f,0.045f,0.032f,0.025f);
        drawPieceEllipsoid(0xFFFFD36A,x,z,lift,scale,0f,0.28f,0.18f,0.045f,0.045f,0.025f);
    }

    private void drawPieceEllipsoid(int color,float rootX,float rootZ,float lift,float rootScale,
                                    float localX,float localY,float localZ,float sx,float sy,float sz) {
        drawPieceMesh(unitSphere(color),rootX,rootZ,lift,rootScale,localX,localY,localZ,sx,sy,sz);
    }

    private void drawPieceMesh(DrawItem item,float rootX,float rootZ,float lift,float rootScale,
                               float localX,float localY,float localZ,float sx,float sy,float sz) {
        Matrix.setIdentityM(modelScratch,0);
        Matrix.rotateM(modelScratch,0,cameraYaw,0f,1f,0f);
        Matrix.translateM(modelScratch,0,rootX,lift,rootZ);
        Matrix.scaleM(modelScratch,0,rootScale,rootScale,rootScale);
        Matrix.translateM(modelScratch,0,localX,localY,localZ);
        Matrix.scaleM(modelScratch,0,sx,sy,sz);
        drawWithModel(item,modelScratch);
    }

    private void draw(DrawItem item, float rotation) {
        Matrix.setIdentityM(modelScratch, 0);
        Matrix.rotateM(modelScratch, 0, rotation + cameraYaw, 0f, 1f, 0f);
        drawWithModel(item, modelScratch);
    }

    private void draw(DrawItem item, float x, float y, float z, float scale) {
        draw(item,x,y,z,scale,scale,scale);
    }

    private void draw(DrawItem item, float x, float y, float z, float sx, float sy, float sz) {
        Matrix.setIdentityM(modelScratch, 0);
        Matrix.rotateM(modelScratch, 0, cameraYaw, 0f, 1f, 0f);
        Matrix.translateM(modelScratch, 0, x, y, z);
        Matrix.scaleM(modelScratch, 0, sx, sy, sz);
        drawWithModel(item, modelScratch);
    }

    private void drawWithModel(DrawItem item, float[] model) {
        if (item == null || item.buffer == null) return;
        Matrix.multiplyMM(mvpScratch, 0, vp, 0, model, 0);
        GLES20.glUniformMatrix4fv(modelLoc, 1, false, model, 0);
        GLES20.glUniformMatrix4fv(mvpLoc, 1, false, mvpScratch, 0);
        item.buffer.position(0);
        GLES20.glVertexAttribPointer(positionLoc, 3, GLES20.GL_FLOAT, false, 40, item.buffer);
        GLES20.glEnableVertexAttribArray(positionLoc);
        item.buffer.position(3);
        GLES20.glVertexAttribPointer(normalLoc, 3, GLES20.GL_FLOAT, false, 40, item.buffer);
        GLES20.glEnableVertexAttribArray(normalLoc);
        item.buffer.position(6);
        GLES20.glVertexAttribPointer(colorLoc, 4, GLES20.GL_FLOAT, false, 40, item.buffer);
        GLES20.glEnableVertexAttribArray(colorLoc);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, item.vertices);
    }

    private DrawItem iconMesh(int icon,int color) {
        int key=31*icon+color;
        DrawItem cached=iconMeshes.get(key); if(cached!=null)return cached;
        float[][] points;
        if(icon==0) {
            points=new float[10][2];
            for(int i=0;i<10;i++){double a=-Math.PI/2+i*Math.PI/5;float r=i%2==0?0.115f:0.052f;points[i][0]=(float)Math.cos(a)*r;points[i][1]=(float)Math.sin(a)*r;}
        } else if(icon==1) points=new float[][]{{0,-0.12f},{0.085f,0},{0,0.12f},{-0.085f,0}};
        else if(icon==2) {
            points=new float[20][2];
            for(int i=0;i<20;i++){double a=2*Math.PI*i/20;points[i][0]=(float)Math.cos(a)*0.105f;points[i][1]=(float)Math.sin(a)*0.105f;}
        } else if(icon==3) points=new float[][]{{-0.085f,-0.085f},{0.085f,-0.085f},{0.085f,0.085f},{-0.085f,0.085f}};
        else points=new float[][]{{-0.035f,-0.12f},{0.035f,-0.12f},{0.035f,-0.035f},{0.12f,-0.035f},{0.12f,0.035f},{0.035f,0.035f},{0.035f,0.12f},{-0.035f,0.12f},{-0.035f,0.035f},{-0.12f,0.035f},{-0.12f,-0.035f},{-0.035f,-0.035f}};
        MeshBuilder b=new MeshBuilder(); b.extrudedPolygon(points,0f,0.025f,color);
        cached=b.build(); iconMeshes.put(key,cached); return cached;
    }

    private DrawItem ringMesh(int color) {
        DrawItem cached=ringMeshes.get(color); if(cached!=null)return cached;
        MeshBuilder b=new MeshBuilder(); int major=28,minor=8; float radius=0.90f, tube=0.10f;
        for(int i=0;i<major;i++) for(int j=0;j<minor;j++) {
            double a=2*Math.PI*i/major, an=2*Math.PI*(i+1)/major;
            double p=2*Math.PI*j/minor, pn=2*Math.PI*(j+1)/minor;
            float[] p00=torusPoint(a,p,radius,tube),p10=torusPoint(an,p,radius,tube),p11=torusPoint(an,pn,radius,tube),p01=torusPoint(a,pn,radius,tube);
            b.tri(p00,p01,p11,color); b.tri(p00,p11,p10,color);
        }
        cached=b.build(); ringMeshes.put(color,cached); return cached;
    }

    private static float[] torusPoint(double a,double p,float radius,float tube) {
        float c=(float)Math.cos(p),s=(float)Math.sin(p),ca=(float)Math.cos(a),sa=(float)Math.sin(a);
        return new float[]{(radius+tube*c)*ca,tube*s,(radius+tube*c)*sa};
    }

    private DrawItem cylinderMesh(int color) {
        DrawItem mesh=cylinderMeshes.get(color);
        if(mesh!=null)return mesh;
        MeshBuilder b=new MeshBuilder();
        int sides=24;
        for(int i=0;i<sides;i++) {
            double a=2*Math.PI*i/sides, c=2*Math.PI*(i+1)/sides;
            float ax=(float)Math.cos(a), az=(float)Math.sin(a), bx=(float)Math.cos(c), bz=(float)Math.sin(c);
            float[] a0={ax,-0.5f,az},a1={ax,0.5f,az},b1={bx,0.5f,bz},b0={bx,-0.5f,bz};
            b.tri(a0,a1,b1,color); b.tri(a0,b1,b0,color);
            b.tri(new float[]{0,0.5f,0},b1,a1,lighten(color,1.16f));
            b.tri(new float[]{0,-0.5f,0},a0,b0,color);
        }
        mesh=b.build(); cylinderMeshes.put(color,mesh); return mesh;
    }

    private DrawItem unitSphere(int color) {
        DrawItem mesh = sphereMeshes.get(color);
        if (mesh == null) {
            mesh = sphere(0f, 0f, 0f, 1f, color);
            sphereMeshes.put(color, mesh);
        }
        return mesh;
    }

    private static DrawItem box(float x, float y, float z, float hx, float hy, float hz, int color) {
        MeshBuilder b = new MeshBuilder();
        b.quad(new float[]{x-hx,y-hy,z+hz},new float[]{x+hx,y-hy,z+hz},new float[]{x+hx,y+hy,z+hz},new float[]{x-hx,y+hy,z+hz},0,0,1,color);
        b.quad(new float[]{x+hx,y-hy,z-hz},new float[]{x-hx,y-hy,z-hz},new float[]{x-hx,y+hy,z-hz},new float[]{x+hx,y+hy,z-hz},0,0,-1,color);
        b.quad(new float[]{x-hx,y+hy,z+hz},new float[]{x+hx,y+hy,z+hz},new float[]{x+hx,y+hy,z-hz},new float[]{x-hx,y+hy,z-hz},0,1,0,lighten(color,1.18f));
        b.quad(new float[]{x-hx,y-hy,z-hz},new float[]{x+hx,y-hy,z-hz},new float[]{x+hx,y-hy,z+hz},new float[]{x-hx,y-hy,z+hz},0,-1,0,color);
        b.quad(new float[]{x-hx,y-hy,z-hz},new float[]{x-hx,y-hy,z+hz},new float[]{x-hx,y+hy,z+hz},new float[]{x-hx,y+hy,z-hz},-1,0,0,color);
        b.quad(new float[]{x+hx,y-hy,z+hz},new float[]{x+hx,y-hy,z-hz},new float[]{x+hx,y+hy,z-hz},new float[]{x+hx,y+hy,z+hz},1,0,0,color);
        return b.build();
    }

    private static DrawItem sphere(float x, float y, float z, float r, int color) {
        MeshBuilder b = new MeshBuilder();
        int latitudes = 16, longitudes = 24;
        for (int lat = 0; lat < latitudes; lat++) {
            double t0 = Math.PI * lat / latitudes, t1 = Math.PI * (lat + 1) / latitudes;
            for (int lon = 0; lon < longitudes; lon++) {
                double p0 = 2 * Math.PI * lon / longitudes, p1 = 2 * Math.PI * (lon + 1) / longitudes;
                float[] a=point(x,y,z,r,t0,p0), c=point(x,y,z,r,t1,p0), d=point(x,y,z,r,t1,p1), e=point(x,y,z,r,t0,p1);
                b.tri(a,d,c,color); b.tri(a,e,d,color);
            }
        }
        return b.build();
    }

    private static float[] point(float x,float y,float z,float r,double t,double p) {
        return new float[]{x+r*(float)(Math.sin(t)*Math.cos(p)), y+r*(float)Math.cos(t), z+r*(float)(Math.sin(t)*Math.sin(p))};
    }

    private static DrawItem cylinderBetween(float ax,float ay,float az,float bx,float by,float bz,float r,int color) {
        MeshBuilder b = new MeshBuilder();
        float dx=bx-ax, dz=bz-az, len=(float)Math.sqrt(dx*dx+dz*dz);
        if (len < 0.0001f) return b.build();
        float px=-dz/len*r, pz=dx/len*r;
        for(int i=0;i<12;i++) {
            double a=2*Math.PI*i/12, c=2*Math.PI*(i+1)/12;
            float ox=(float)Math.cos(a)*px, oy=(float)Math.sin(a)*r, oz=(float)Math.cos(a)*pz;
            float nx=(float)Math.cos(c)*px, ny=(float)Math.sin(c)*r, nz=(float)Math.cos(c)*pz;
            float[] p1={ax+ox,ay+oy,az+oz}, p2={bx+ox,by+oy,bz+oz}, p3={bx+nx,by+ny,bz+nz}, p4={ax+nx,ay+ny,az+nz};
            b.tri(p1,p2,p3,color); b.tri(p1,p3,p4,color);
        }
        return b.build();
    }

    private static int lighten(int c,float f) {
        int a=(c>>>24)&255, r=Math.min(255,(int)(((c>>>16)&255)*f)), g=Math.min(255,(int)(((c>>>8)&255)*f)), b=Math.min(255,(int)((c&255)*f));
        return (a<<24)|(r<<16)|(g<<8)|b;
    }

    private static int darken(int c) {
        int a=(c>>>24)&255,r=(int)(((c>>>16)&255)*0.66f),g=(int)(((c>>>8)&255)*0.66f),b=(int)((c&255)*0.66f);
        return (a<<24)|(r<<16)|(g<<8)|b;
    }

    private static int linkProgram(String vertex, String fragment) {
        int vs=compile(GLES20.GL_VERTEX_SHADER,vertex), fs=compile(GLES20.GL_FRAGMENT_SHADER,fragment);
        int p=GLES20.glCreateProgram(); GLES20.glAttachShader(p,vs); GLES20.glAttachShader(p,fs); GLES20.glLinkProgram(p);
        int[] status=new int[1]; GLES20.glGetProgramiv(p,GLES20.GL_LINK_STATUS,status,0);
        if(status[0]==0) { String log=GLES20.glGetProgramInfoLog(p); GLES20.glDeleteProgram(p); throw new IllegalStateException("3D shader link failed: "+log); }
        GLES20.glDeleteShader(vs); GLES20.glDeleteShader(fs); return p;
    }
    private static int compile(int type,String source) {
        int shader=GLES20.glCreateShader(type); GLES20.glShaderSource(shader,source); GLES20.glCompileShader(shader);
        int[] status=new int[1]; GLES20.glGetShaderiv(shader,GLES20.GL_COMPILE_STATUS,status,0);
        if(status[0]==0) { String log=GLES20.glGetShaderInfoLog(shader); GLES20.glDeleteShader(shader); throw new IllegalStateException("3D shader compile failed: "+log); }
        return shader;
    }

    private static final class DrawItem {
        final FloatBuffer buffer; final int vertices;
        DrawItem(float[] data) { buffer=ByteBuffer.allocateDirect(data.length*4).order(ByteOrder.nativeOrder()).asFloatBuffer(); buffer.put(data).position(0); vertices=data.length/10; }
    }
    private static final class MeshBuilder {
        final ArrayList<Float> data=new ArrayList<>();
        void quad(float[] a,float[] b,float[] c,float[] d,float nx,float ny,float nz,int color) { tri(a,b,c,nx,ny,nz,color); tri(a,c,d,nx,ny,nz,color); }
        void tri(float[] a,float[] b,float[] c,int color) {
            float ux=b[0]-a[0],uy=b[1]-a[1],uz=b[2]-a[2], vx=c[0]-a[0],vy=c[1]-a[1],vz=c[2]-a[2];
            float nx=uy*vz-uz*vy, ny=uz*vx-ux*vz, nz=ux*vy-uy*vx, m=(float)Math.sqrt(nx*nx+ny*ny+nz*nz);
            if(m>0){nx/=m;ny/=m;nz/=m;} tri(a,b,c,nx,ny,nz,color);
        }
        void tri(float[] a,float[] b,float[] c,float nx,float ny,float nz,int color) { vertex(a,nx,ny,nz,color);vertex(b,nx,ny,nz,color);vertex(c,nx,ny,nz,color); }
        void triUp(float[] a,float[] b,float[] c,int color) {
            float ux=b[0]-a[0],uz=b[2]-a[2],vx=c[0]-a[0],vz=c[2]-a[2];
            if(uz*vx-ux*vz<0) tri(a,c,b,color); else tri(a,b,c,color);
        }
        void extrudedPolygon(float[][] points,float centerY,float depth,int color) {
            if(points.length<3)return;
            float top=centerY+depth*0.5f,bottom=centerY-depth*0.5f;
            float[] tc={0,top,0},bc={0,bottom,0};
            for(int i=0;i<points.length;i++) {
                int next=(i+1)%points.length;
                float[] ta={points[i][0],top,points[i][1]},tb={points[next][0],top,points[next][1]};
                float[] ba={points[i][0],bottom,points[i][1]},bb={points[next][0],bottom,points[next][1]};
                triUp(tc,ta,tb,color); triUp(bc,bb,ba,color);
                tri(ta,bb,ba,color); tri(ta,tb,bb,color);
            }
        }
        void vertex(float[] p,float nx,float ny,float nz,int color) {
            data.add(p[0]);data.add(p[1]);data.add(p[2]);data.add(nx);data.add(ny);data.add(nz);
            data.add(((color>>16)&255)/255f);data.add(((color>>8)&255)/255f);data.add((color&255)/255f);data.add(((color>>>24)&255)/255f);
        }
        DrawItem build(){float[] a=new float[data.size()];for(int i=0;i<a.length;i++)a[i]=data.get(i);return new DrawItem(a);}
    }
}
