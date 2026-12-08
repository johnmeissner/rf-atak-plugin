// Compile-only stand-in for a TAKX API type (takx/api-stubs/README.md). Not TAKX code; never packaged.
package gov.takx.api.plugin.app;

public interface IAppPlugin
{
    void start() throws Exception;

    void stop() throws Exception;

    void shutdown() throws Exception;
}
