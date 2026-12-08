package com.atakmap.android.ipc;
public class AtakBroadcast { static public class DocumentedIntentFilter extends android.content.IntentFilter {
 public DocumentedIntentFilter(){} public DocumentedIntentFilter addAction(final String action, final String description){return this;} } }
