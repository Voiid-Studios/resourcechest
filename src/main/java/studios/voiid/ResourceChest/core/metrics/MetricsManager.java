package studios.voiid.ResourceChest.core.metrics;

import dev.faststats.ErrorTracker;
import dev.faststats.bukkit.BukkitContext;
import dev.faststats.data.Metric;
import studios.voiid.ResourceChest.core.PluginContext;
import studios.voiid.ResourceChest.utils.DownloadSource;

public final class MetricsManager {
    private static final String PROJECT_TOKEN = "1dacfad4e98548cc85f69c98136a98b2";

    private static final ErrorTracker ERROR_TRACKER = ErrorTracker.contextAware().ignoreError(ClassNotFoundException.class);

    private final PluginContext context;
    private final long startTime = System.currentTimeMillis();
    private BukkitContext bukkitContext;
    private String downloadSource;
    private String activeToken;

    public MetricsManager(PluginContext context) {
        this.context = context;
    }

    public void start() {
        String token = System.getProperty("resourcechest.faststats.token",
                context.getConfigManager().getConfig().getString("Config.metrics_id", PROJECT_TOKEN)).trim();
        if (token.equals(activeToken)) return;
        stop();
        if (token.isEmpty()) return;

        downloadSource = DownloadSource.detect(context.getPlugin());

        ERROR_TRACKER.getAttributes().put("download_source", downloadSource);

        bukkitContext = new BukkitContext.Factory(context.getPlugin(), token)
                .errorTrackerService(ERROR_TRACKER)
                .metrics(factory -> factory
                        .addMetric(Metric.string("download_source", () -> downloadSource))
                        .addMetric(Metric.number("uptime_days", () -> (System.currentTimeMillis() - startTime) / (1000L * 60 * 60 * 24)))
                        .create())
                .create();

        bukkitContext.ready();
        activeToken = token;
    }

    public void stop() {
        if (bukkitContext != null) {
            bukkitContext.shutdown();
            bukkitContext = null;
            activeToken = null;
        }
    }

    public static ErrorTracker getErrorTracker() {
        return ERROR_TRACKER;
    }
}