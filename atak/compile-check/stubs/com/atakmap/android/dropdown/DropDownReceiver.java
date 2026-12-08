package com.atakmap.android.dropdown;
public abstract class DropDownReceiver extends android.content.BroadcastReceiver {
 public static final double THREE_EIGHTHS_WIDTH=0.375, FULL_HEIGHT=1, FULL_WIDTH=1, HALF_HEIGHT=0.5;
 protected DropDownReceiver(com.atakmap.android.maps.MapView m){}
 abstract protected void disposeImpl();
 public void showDropDown(android.view.View v,double a,double b,double c,double d){}
 final public boolean isVisible(){return false;} final public com.atakmap.android.maps.MapView getMapView(){return null;} }
