// Compile-only stand-in for a TAKX API type (takx/api-stubs/README.md). Not TAKX code; never packaged.
package gov.takx.api.plugin.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface PluginDescriptor
{
    String name();

    String description() default "";

    String longDescription() default "";

    String vendor() default "";

    String copyright() default "";
}
