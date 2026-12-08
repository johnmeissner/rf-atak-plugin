// Compile-only stand-in for a TAKX API type (takx/api-stubs/README.md). Not TAKX code; never packaged.
package gov.tak.api.comms.commo;

public interface ICotSendListener
{
    void cotMessageSent(String cotMessage);
}
