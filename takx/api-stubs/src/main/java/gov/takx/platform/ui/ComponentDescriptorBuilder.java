// Compile-only stand-in for a TAKX API type (takx/api-stubs/README.md). Not TAKX code; never packaged.
package gov.takx.platform.ui;

import gov.takx.api.ui.ComponentPosition;

import java.awt.Component;
import java.net.URL;

public class ComponentDescriptorBuilder
{
    public ComponentDescriptorBuilder(Component component, String name)
    {
    }

    public ComponentDescriptorBuilder setIcon(URL url)
    {
        return this;
    }

    public ComponentDescriptorBuilder setTooltipText(String tooltipText)
    {
        return this;
    }

    public ComponentDescriptorBuilder setComponentPosition(ComponentPosition componentPosition)
    {
        return this;
    }

    public ComponentDescriptorBuilder setToolbarButtonVisible(boolean buttonVisible)
    {
        return this;
    }

    public ComponentDescriptorBuilder setCloseable(boolean closeable)
    {
        return this;
    }

    public ComponentDescriptor build()
    {
        return new ComponentDescriptor();
    }
}
