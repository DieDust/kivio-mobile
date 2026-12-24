-keep class app.kivio.agent.MenuScope { *; }
-keepclassmembers class app.kivio.agent.PlanFile {
    public byte[] load(int);
    public void save(int, byte[]);
}
-keep class app.kivio.agent.AssistMenu { *; }
-dontwarn io.github.libxposed.api.**
-keep class app.kivio.agent.SystemDisplayModule { *; }
-keep class app.kivio.agent.SystemDisplayModule$* { *; }
-keep class app.kivio.agent.DisplayLaunch { *; }
-keep class app.kivio.agent.DisplayLaunch$* { *; }
-keep class app.kivio.agent.DisplayTasks { *; }
-keep class app.kivio.agent.DisplayTasks$* { *; }
-keep class app.kivio.agent.DisplayHost { *; }
-keep class app.kivio.agent.DisplayHost$* { *; }
-keep class rikka.shizuku.ShizukuProvider { *; }
