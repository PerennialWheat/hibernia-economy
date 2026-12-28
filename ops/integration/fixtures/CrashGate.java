import com.sun.jdi.Bootstrap;
import com.sun.jdi.connect.ListeningConnector;
import com.sun.jdi.event.BreakpointEvent;
import com.sun.jdi.event.ClassPrepareEvent;
import com.sun.jdi.request.EventRequest;

import java.nio.file.Files;
import java.nio.file.Path;

/** Test-only debugger. Stop the disposable VM at the exact boundary, before any delivery. */
public final class CrashGate {
    public static void main(String[] args) throws Exception {
        String type = "io.paradaux.treasury.elements." + switch (args[0]) {
            case "unpaid" -> "ShopPayments$Settlement";
            case "paid" -> "ElementsSaleHandler$Payment";
            default -> throw new IllegalArgumentException(args[0]);
        };
        ListeningConnector listener = Bootstrap.virtualMachineManager().listeningConnectors().stream()
                .filter(c -> c.name().equals("com.sun.jdi.SocketListen")).findFirst().orElseThrow();
        var options = listener.defaultArguments();
        options.get("localAddress").setValue("127.0.0.1");
        options.get("timeout").setValue("30000");
        String address = listener.startListening(options);
        Files.writeString(Path.of("gate.address"), address);
        var vm = listener.accept(options);
        listener.stopListening(options);
        var requests = vm.eventRequestManager();
        var prepare = requests.createClassPrepareRequest();
        prepare.addClassFilter(type);
        prepare.setSuspendPolicy(EventRequest.SUSPEND_ALL);
        prepare.enable();
        while (true) {
            var events = vm.eventQueue().remove();
            for (var event : events) {
                if (event instanceof ClassPrepareEvent loaded) {
                    var constructor = loaded.referenceType().methodsByName("<init>").getFirst();
                    var stop = requests.createBreakpointRequest(constructor.location());
                    stop.setSuspendPolicy(EventRequest.SUSPEND_ALL);
                    stop.enable();
                } else if (event instanceof BreakpointEvent) {
                    Files.writeString(Path.of("gate.hit"), type);
                    // Keep every thread paused until the runner terminates its own server.
                    Thread.sleep(60000);
                    throw new IllegalStateException("Runner did not terminate the suspended server");
                }
            }
            events.resume();
        }
    }
}
