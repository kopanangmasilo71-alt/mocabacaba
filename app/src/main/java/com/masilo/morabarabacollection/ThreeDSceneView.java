package com.masilo.morabarabacollection;

import android.content.Context;
import android.graphics.PixelFormat;
import android.opengl.GLSurfaceView;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.os.SystemClock;

/**
 * OpenGL ES 2 scene host for the collection's 3D migration. This view owns a
 * perspective camera and a depth-buffered renderer; game rules remain in the
 * existing activities/panels and will feed scene state through setScene().
 */
public final class ThreeDSceneView extends GLSurfaceView {
    private final ThreeDSceneRenderer sceneRenderer;
    private float lastTouchX, lastTouchY, downX, downY, downTime, lastPinchSpan;
    private boolean cameraGesture;
    private volatile View inputTarget;
    private int lastGameStateHash = Integer.MIN_VALUE;
    private int lastTheme = -1;
    private long lastSyncAt;
    private volatile float[] hitNodeWorld = new float[0], hitNodeCanvas = new float[0];
    private volatile float[] hitPieceWorld = new float[0], hitPieceCanvas = new float[0];
    private volatile float[] hitPieceHeights = new float[0], hitPieceScales = new float[0];

    public ThreeDSceneView(Context context) { this(context, null); }

    public ThreeDSceneView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setEGLContextClientVersion(2);
        setEGLConfigChooser(8, 8, 8, 8, 16, 0);
        getHolder().setFormat(PixelFormat.TRANSLUCENT);
        setZOrderMediaOverlay(true);
        setPreserveEGLContextOnPause(true);
        sceneRenderer = new ThreeDSceneRenderer();
        setRenderer(sceneRenderer);
        setRenderMode(RENDERMODE_CONTINUOUSLY);
    }

    /** Supply normalized board coordinates (x,z in [-1,1]) and piece owners. */
    public void setScene(float[] nodeXZ, int[][] edges, int[] nodeStates, float[] pieceXZ, float[] pieceHeights,
                         float[] pieceScales, int[] pieceOwners, int[] pieceKinds, int[] pieceColors,
                         int[] pieceIcons, int[] pieceStates) {
        queueEvent(() -> sceneRenderer.setScene(nodeXZ, edges, nodeStates, pieceXZ, pieceHeights,
                pieceScales, pieceOwners, pieceKinds, pieceColors, pieceIcons, pieceStates));
    }

    /** Find the optional scene overlay and feed it the live state from a legacy panel. */
    static void syncFromPanel(View source, Circle[] circles, Line[] lines, Piece[] sideA, Piece[] sideB) {
        if (source == null) return;
        View root = source.getRootView();
        ThreeDSceneView scene = root.findViewById(R.id.game_scene_3d);
        if (scene != null) {
            long now=SystemClock.uptimeMillis();
            if(now-scene.lastSyncAt<33L)return;
            scene.lastSyncAt=now;
            scene.setInputTarget(source);
            int theme=themeFor(source);
            if(theme!=scene.lastTheme){scene.lastTheme=theme;scene.queueEvent(()->scene.sceneRenderer.setTheme(theme));}
            scene.setGameState(circles, lines, sideA, sideB);
        }
    }

    private void setInputTarget(View target) { inputTarget = target; }

    private static int themeFor(View panel) {
        if(panel instanceof SpiderPanel)return 3;
        if(panel instanceof AlquerquePanel)return 1;
        if(panel instanceof RabbitPanel || panel instanceof RabbitPanelMultiplayer || panel instanceof RabbitPannel1)return 2;
        if(panel instanceof GamePanel2)return 4;
        return 0;
    }

    /** Adapt existing 2D game state into the shared 3D scene coordinate system. */
    public void setGameState(Circle[] circles, Line[] lines, Piece[] sideA, Piece[] sideB) {
        if (circles == null) return;
        float minX=Float.MAX_VALUE, maxX=-Float.MAX_VALUE, minY=Float.MAX_VALUE, maxY=-Float.MAX_VALUE;
        for (Circle c : circles) if (c != null) {
            minX=Math.min(minX,c.getX()); maxX=Math.max(maxX,c.getX());
            minY=Math.min(minY,c.getY()); maxY=Math.max(maxY,c.getY());
        }
        if (minX == Float.MAX_VALUE) return;
        float spanX=Math.max(1f,maxX-minX), spanY=Math.max(1f,maxY-minY);
        float worldScale=3.5f/Math.max(spanX,spanY), centerX=(minX+maxX)*0.5f, centerY=(minY+maxY)*0.5f;
        float[] nodes=new float[circles.length*2];
        java.util.Arrays.fill(nodes,Float.NaN);
        float[] nodeCanvas=new float[circles.length*2];
        int[] nodeStates=new int[circles.length];
        java.util.Arrays.fill(nodeCanvas,Float.NaN);
        for(int i=0;i<circles.length;i++) if(circles[i]!=null) {
            nodes[i*2]=(circles[i].getX()-centerX)*worldScale;
            nodes[i*2+1]=(circles[i].getY()-centerY)*worldScale;
            nodeCanvas[i*2]=circles[i].getX(); nodeCanvas[i*2+1]=circles[i].getY();
            nodeStates[i]=circles[i].isTarget()?1:0;
        }
        java.util.ArrayList<int[]> links=new java.util.ArrayList<>();
        if(lines!=null) for(Line line:lines) if(line!=null) {
            int a=nearestCircle(circles,line.getX1(),line.getY1()), b=nearestCircle(circles,line.getX2(),line.getY2());
            if(a>=0 && b>=0 && a!=b) links.add(new int[]{a,b});
        }
        java.util.ArrayList<Float> piecePositions=new java.util.ArrayList<>();
        java.util.ArrayList<Float> pieceHeightsList=new java.util.ArrayList<>();
        java.util.ArrayList<Float> pieceScalesList=new java.util.ArrayList<>();
        java.util.ArrayList<Float> pieceCanvas=new java.util.ArrayList<>();
        java.util.ArrayList<Integer> pieceSides=new java.util.ArrayList<>();
        java.util.ArrayList<Integer> pieceKindsList=new java.util.ArrayList<>();
        java.util.ArrayList<Integer> pieceColorsList=new java.util.ArrayList<>();
        java.util.ArrayList<Integer> pieceIconsList=new java.util.ArrayList<>();
        java.util.ArrayList<Integer> pieceStatesList=new java.util.ArrayList<>();
        appendPieces(sideA,1,centerX,centerY,worldScale,piecePositions,pieceHeightsList,pieceScalesList,pieceCanvas,pieceSides,pieceKindsList,pieceColorsList,pieceIconsList,pieceStatesList);
        appendPieces(sideB,0,centerX,centerY,worldScale,piecePositions,pieceHeightsList,pieceScalesList,pieceCanvas,pieceSides,pieceKindsList,pieceColorsList,pieceIconsList,pieceStatesList);
        float[] positions=new float[piecePositions.size()]; int[] sides=new int[pieceSides.size()];
        float[] heights=new float[pieceHeightsList.size()],scales=new float[pieceScalesList.size()];
        int[] kinds=new int[pieceKindsList.size()], colors=new int[pieceColorsList.size()];
        int[] icons=new int[pieceIconsList.size()], states=new int[pieceStatesList.size()];
        float[] pieceCanvasXY=new float[pieceCanvas.size()];
        for(int i=0;i<positions.length;i++) positions[i]=piecePositions.get(i);
        for(int i=0;i<heights.length;i++) heights[i]=pieceHeightsList.get(i);
        for(int i=0;i<scales.length;i++) scales[i]=pieceScalesList.get(i);
        for(int i=0;i<sides.length;i++) sides[i]=pieceSides.get(i);
        for(int i=0;i<kinds.length;i++) kinds[i]=pieceKindsList.get(i);
        for(int i=0;i<colors.length;i++) colors[i]=pieceColorsList.get(i);
        for(int i=0;i<icons.length;i++) icons[i]=pieceIconsList.get(i);
        for(int i=0;i<states.length;i++) states[i]=pieceStatesList.get(i);
        for(int i=0;i<pieceCanvasXY.length;i++) pieceCanvasXY[i]=pieceCanvas.get(i);
        int[][] edgeArray=links.toArray(new int[0][]);
        int stateHash=java.util.Arrays.hashCode(nodes);
        stateHash=31*stateHash+java.util.Arrays.deepHashCode(edgeArray);
        stateHash=31*stateHash+java.util.Arrays.hashCode(nodeStates);
        stateHash=31*stateHash+java.util.Arrays.hashCode(positions);
        stateHash=31*stateHash+java.util.Arrays.hashCode(heights);
        stateHash=31*stateHash+java.util.Arrays.hashCode(scales);
        stateHash=31*stateHash+java.util.Arrays.hashCode(sides);
        stateHash=31*stateHash+java.util.Arrays.hashCode(kinds);
        stateHash=31*stateHash+java.util.Arrays.hashCode(colors);
        stateHash=31*stateHash+java.util.Arrays.hashCode(icons);
        stateHash=31*stateHash+java.util.Arrays.hashCode(states);
        stateHash=31*stateHash+java.util.Arrays.hashCode(nodeCanvas);
        stateHash=31*stateHash+java.util.Arrays.hashCode(pieceCanvasXY);
        if(stateHash==lastGameStateHash)return;
        lastGameStateHash=stateHash;
        hitNodeWorld=nodes.clone(); hitNodeCanvas=nodeCanvas;
        hitPieceWorld=positions.clone(); hitPieceCanvas=pieceCanvasXY;
        hitPieceHeights=heights.clone(); hitPieceScales=scales.clone();
        setScene(nodes,edgeArray,nodeStates,positions,heights,scales,sides,kinds,colors,icons,states);
    }

    private static int nearestCircle(Circle[] circles,float x,float y) {
        int best=-1; float distance=Float.MAX_VALUE;
        for(int i=0;i<circles.length;i++) if(circles[i]!=null) {
            float dx=circles[i].getX()-x,dy=circles[i].getY()-y,d=dx*dx+dy*dy;
            if(d<distance){distance=d;best=i;}
        }
        if (best < 0) return -1;
        float snap = Math.max(6f, (float) circles[best].getRadius() * 0.75f);
        return distance <= snap * snap ? best : -1;
    }

    private static void appendPieces(Piece[] pieces,int side,float centerX,float centerY,float worldScale,
                                    java.util.ArrayList<Float> positions,java.util.ArrayList<Float> heights,
                                    java.util.ArrayList<Float> scales,java.util.ArrayList<Float> canvasXY,
                                    java.util.ArrayList<Integer> sides,java.util.ArrayList<Integer> kinds,
                                    java.util.ArrayList<Integer> colors,java.util.ArrayList<Integer> icons,
                                    java.util.ArrayList<Integer> states) {
        if(pieces==null)return;
        for(Piece p:pieces) if(p!=null) {
            p.update();
            positions.add((p.getX()-centerX)*worldScale);
            positions.add((p.getY()-centerY)*worldScale);
            heights.add(-p.getFloatOffset()*worldScale);
            scales.add(p.getTotalScale());
            canvasXY.add(p.getX()); canvasXY.add(p.getY());
            sides.add(side);
            kinds.add(p instanceof RabbitPiece ? 1 : p instanceof DogPiece ? 2 + ((DogPiece) p).getDogVariant() % 4 : 0);
            colors.add(p.getBaseColor());
            icons.add(p.getIconType()==null?0:p.getIconType().ordinal());
            states.add((p.isHighlighted()?1:0)|(p.isTurn()?2:0));
        }
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            lastTouchX = downX = event.getX();
            lastTouchY = downY = event.getY();
            downTime = event.getDownTime();
            cameraGesture = false;
            return true;
        }
        if (action == MotionEvent.ACTION_POINTER_DOWN && event.getPointerCount() >= 2) {
            cameraGesture = true;
            lastPinchSpan=pointerSpan(event);
            return true;
        }
        if (action == MotionEvent.ACTION_MOVE) {
            if(event.getPointerCount()>=2) {
                cameraGesture=true;
                float span=pointerSpan(event), delta=span-lastPinchSpan;
                lastPinchSpan=span;
                queueEvent(() -> sceneRenderer.zoomCamera(delta));
                return true;
            }
            float dx = event.getX() - lastTouchX, dy = event.getY() - lastTouchY;
            if (Math.hypot(event.getX() - downX, event.getY() - downY) > 18f) cameraGesture = true;
            lastTouchX = event.getX(); lastTouchY = event.getY();
            if (cameraGesture) queueEvent(() -> sceneRenderer.orbitCamera(dx, dy));
            return true;
        }
        if (action == MotionEvent.ACTION_UP) {
            if (!cameraGesture && inputTarget != null) {
                dispatchTap(event.getX(), event.getY(), event.getEventTime());
            } else if (!cameraGesture) performClick();
            return true;
        }
        if(action==MotionEvent.ACTION_POINTER_UP && event.getPointerCount()>1) {
            int remaining=event.getActionIndex()==0?1:0;
            lastTouchX=event.getX(remaining); lastTouchY=event.getY(remaining);
            return true;
        }
        return action == MotionEvent.ACTION_CANCEL;
    }

    private static float pointerSpan(MotionEvent event) {
        float dx=event.getX(0)-event.getX(1),dy=event.getY(0)-event.getY(1);
        return (float)Math.hypot(dx,dy);
    }

    private void dispatchTap(float x, float y, long eventTime) {
        float[] canvasPoint = pickCanvasPoint(x, y);
        if (canvasPoint == null) return;
        MotionEvent down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, canvasPoint[0], canvasPoint[1], 0);
        MotionEvent up = MotionEvent.obtain(downTime, eventTime, MotionEvent.ACTION_UP, canvasPoint[0], canvasPoint[1], 0);
        inputTarget.dispatchTouchEvent(down);
        inputTarget.dispatchTouchEvent(up);
        down.recycle(); up.recycle();
    }

    private float[] pickCanvasPoint(float screenX, float screenY) {
        float bestDistance=36f*36f;
        float[] picked=null, projected=new float[2];
        float[] world=hitPieceWorld, canvas=hitPieceCanvas, lifts=hitPieceHeights, scales=hitPieceScales;
        for(int i=0,p=0;i+1<world.length && i+1<canvas.length;i+=2,p++) {
            float lift=p<lifts.length?lifts[p]:0f, scale=p<scales.length?scales[p]:1f;
            if(!sceneRenderer.project(world[i],lift+0.34f*scale,world[i+1],projected)) continue;
            float dx=projected[0]-screenX,dy=projected[1]-screenY,d=dx*dx+dy*dy;
            if(d<bestDistance){bestDistance=d;picked=new float[]{canvas[i],canvas[i+1]};}
        }
        world=hitNodeWorld; canvas=hitNodeCanvas;
        for(int i=0;i+1<world.length && i+1<canvas.length;i+=2) {
            if(Float.isNaN(canvas[i]) || !sceneRenderer.project(world[i],0.035f,world[i+1],projected)) continue;
            float dx=projected[0]-screenX,dy=projected[1]-screenY,d=dx*dx+dy*dy;
            if(d<bestDistance){bestDistance=d;picked=new float[]{canvas[i],canvas[i+1]};}
        }
        return picked;
    }

    @Override public boolean performClick() { super.performClick(); return true; }

    @Override public void onPause() { super.onPause(); }
    @Override public void onResume() { super.onResume(); }
}
