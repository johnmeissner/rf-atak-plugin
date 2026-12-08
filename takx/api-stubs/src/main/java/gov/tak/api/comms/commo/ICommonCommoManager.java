// Compile-only stand-in for a TAKX API type (takx/api-stubs/README.md). Not TAKX code; never packaged.
package gov.tak.api.comms.commo;

import com.atakmap.commoncommo.CommoException;

import java.net.URI;

public interface ICommonCommoManager
{
    void addCotSendListener(ICotSendListener listener);

    void removeCotSendListener(ICotSendListener listener);

    void addInput(URI inputUri, boolean forGenericData);

    void removeInput(URI inputUri);

    void broadcastCoT(String cotMessage) throws CommoException;
}
