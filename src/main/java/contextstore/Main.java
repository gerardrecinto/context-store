package contextstore;

import java.nio.file.Path;
import java.time.Clock;

public final class Main {
    public static void main(String[] args) throws Exception {
        String cmd = args.length > 0 ? args[0] : "serve";
        switch (cmd) {
            case "demo" -> Demo.run();
            case "serve" -> serve(args);
            default -> System.err.println("usage: java -jar context-store.jar [serve [--port 8080] [--data ./data] | demo]");
        }
    }

    private static void serve(String[] args) throws Exception {
        int port = 8080;
        Path data = Path.of("data");
        for (int i = 1; i + 1 < args.length; i += 2) {
            if (args[i].equals("--port")) port = Integer.parseInt(args[i + 1]);
            else if (args[i].equals("--data")) data = Path.of(args[i + 1]);
        }
        HttpApi api = new HttpApi(ContextService.open(data, Clock.systemUTC()), port, System.getenv("CONTEXT_AUDIT_TOKEN"));
        api.start();
        System.out.println("context-store listening on http://127.0.0.1:" + api.port() + " (data: " + data + ")");
    }
}
