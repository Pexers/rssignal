# Glance's RunCallbackAction instantiates ActionCallback implementations via
# Class.forName(name).getDeclaredConstructor().newInstance(). Glance's consumer
# rules keep the class names, but R8 full mode still strips no-arg constructors.
-keep public class * implements androidx.glance.appwidget.action.ActionCallback {
    public <init>();
}
