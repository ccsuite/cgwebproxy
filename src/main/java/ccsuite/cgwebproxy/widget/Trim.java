package ccsuite.cgwebproxy.widget;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;

/**
 * The idle trim of the resident-apps policy: after the work is done, one garbage collection and then the working set is handed back to Windows
 * (SetProcessWorkingSetSize with -1, -1); the pages come back in milliseconds when the app next draws. Once per idle stretch, never in a loop.
 */
final class Trim {
    static final MethodHandle SET, SELF;

    static {
        MethodHandle set = null, self = null;
        try {
            var k32 = SymbolLookup.libraryLookup("kernel32", Arena.global());
            var linker = Linker.nativeLinker();
            self = linker.downcallHandle(k32.find("GetCurrentProcess").orElseThrow(), FunctionDescriptor.of(ValueLayout.ADDRESS));
            set = linker.downcallHandle(k32.find("SetProcessWorkingSetSize").orElseThrow(), FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG));
        } catch (Throwable notWindows) { /* no trim off Windows */ }
        SET = set;
        SELF = self;
    }

    static void run() {
        System.gc();
        if (SET == null) return;
        try { SET.invoke(SELF.invoke(), -1L, -1L); } catch (Throwable e) { System.err.println("trim: " + e); }
    }
}
