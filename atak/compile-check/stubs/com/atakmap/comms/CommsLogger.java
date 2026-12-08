package com.atakmap.comms; import com.atakmap.coremap.cot.event.CotEvent;
public interface CommsLogger { void logSend(CotEvent msg, String destination); void logSend(CotEvent msg, String[] toUIDs); void logReceive(CotEvent msg, String rxid, String server); void dispose(); }
