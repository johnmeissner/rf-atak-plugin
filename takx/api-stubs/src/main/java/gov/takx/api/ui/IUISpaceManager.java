// Compile-only stand-in for a TAKX API type (takx/api-stubs/README.md). Not TAKX code; never packaged.
package gov.takx.api.ui;

import gov.takx.api.toolbar.IToolbarButton;
import gov.takx.platform.ui.ComponentDescriptor;

import java.awt.Component;

public interface IUISpaceManager
{
    IToolbarButton addComponent(ComponentDescriptor componentDescriptor, Component component);

    void removeComponent(Component component);

    void showComponent(Component component);
}
