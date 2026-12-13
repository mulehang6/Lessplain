import com.sun.jdi.IncompatibleThreadStateException;
import com.sun.jdi.IntegerValue;
import com.sun.jdi.VirtualMachine;
import com.sun.jdi.Bootstrap;
import com.sun.jdi.event.BreakpointEvent;
import com.sun.jdi.event.ClassPrepareEvent;
import com.sun.jdi.request.EventRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * JDK 21 独立实验。只启动下方自带的结算程序，不连接 IDE 或已有进程。
 * 在此文件所在目录运行 javac -g ThresholdTrace.java 和 java --add-modules jdk.jdi ThresholdTrace。
 */
public class ThresholdTrace {
    public static void main(String[] args) throws Exception {
        record(EventRequest.SUSPEND_NONE, "SUSPEND_NONE");
        record(EventRequest.SUSPEND_EVENT_THREAD, "SUSPEND_EVENT_THREAD");
    }

    private static void record(int policy, String mode) throws Exception {
        var launcher = Bootstrap.virtualMachineManager().defaultConnector();
        var options = launcher.defaultArguments();
        options.get("main").setValue("Checkout");
        options.get("options").setValue("-cp .");
        VirtualMachine vm = launcher.launch(options);
        Process child = vm.process();
        try {
            var requests = vm.eventRequestManager();
            var watch = requests.createClassPrepareRequest();
            watch.addClassFilter("Checkout");
            // 两组均在类准备时装好断点。实验只改变命中 price 时的挂起策略。
            watch.setSuspendPolicy(EventRequest.SUSPEND_EVENT_THREAD);
            watch.enable();
            var amounts = new ArrayList<String>();
            while (amounts.size() < 3) {
                var events = vm.eventQueue().remove(30_000);
                if (events == null) throw new IllegalStateException("等待事件超时");
                try {
                    for (var event : events) {
                        if (event instanceof ClassPrepareEvent ready) {
                            var method = ready.referenceType().methodsByName("price", "(I)I").getFirst();
                            var breakpoint = requests.createBreakpointRequest(method.location());
                            breakpoint.setSuspendPolicy(policy);
                            breakpoint.enable();
                        }
                        if (event instanceof BreakpointEvent hit) {
                            String amount;
                            try {
                                var frame = hit.thread().frame(0);
                                var variable = frame.visibleVariableByName("amount");
                                amount = Integer.toString(((IntegerValue) frame.getValue(variable)).value());
                            } catch (IncompatibleThreadStateException notSuspended) {
                                amount = "unavailable";
                            }
                            amounts.add(amount);
                            System.out.println(mode + "  #" + amounts.size() + "  " +
                                hit.location().sourceName() + ":" + hit.location().lineNumber() + "  amount=" + amount);
                        }
                    }
                } finally {
                    events.resume();
                }
            }
            child.getOutputStream().close();
            if (!child.waitFor(30, TimeUnit.SECONDS) || child.exitValue() != 0)
                throw new IllegalStateException("示例未正常结束");
            var total = new String(child.getInputStream().readAllBytes()).trim();
            System.out.println(mode + "  total=" + total);
            var expected = policy == EventRequest.SUSPEND_NONE
                ? List.of("unavailable", "unavailable", "unavailable") : List.of("80", "100", "120");
            if (!amounts.equals(expected) || !total.equals("278")) throw new AssertionError(mode);
        } finally {
            if (child.isAlive()) child.destroyForcibly();
        }
    }
}

class Checkout {
    static int price(int amount) {
        return amount >= 100 ? amount * 9 / 10 : amount;
    }

    public static void main(String[] args) throws Exception {
        System.out.println(price(80) + price(100) + price(120));
        // 计算结束后保持 JVM 存活，防止不挂起组的事件还没读完进程就退出。
        System.in.read();
    }
}
