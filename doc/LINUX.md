## Linux notes

Like [macOS](MACOS.md) and [Windows](WINDOWS.md), Linux has some specific concerns and idiosynchrasies that Jaunch must accommodate.

### musl-based distributions

Most Linux distributions use the GNU C library (glibc), but some, such as [Alpine Linux](https://alpinelinux.org/), use [musl](https://musl.libc.org/) instead. Programs built for one cannot load libraries built for the other. In particular, a glibc-based launcher cannot start a musl-based Java or Python, nor vice versa.

To support musl-based distributions, ship these additional files with your application:

* `<app>-linux-musl-<arch>` - the native launcher, built for musl.
* `jaunch/jaunch-linux-musl-<arch>` - a shell script that runs the configurator.
* `jaunch/glibc-<arch>/` - the glibc libraries needed by the configurator.
* `jaunch/jaunch-linux-<arch>` - the usual Linux configurator.

The `<app>.sh` launch script selects the musl launcher automatically as appropriate.

#### How it works

The native launcher must use the same C library as the runtimes it launches. But the configurator need not, because it is a separate short-lived process. This is fortunate, because Kotlin Native [does not support musl](https://youtrack.jetbrains.com/issue/KT-38876). So on musl-based systems, we run the glibc-based configurator using its own private copy of glibc. The runtime that ultimately launches is not affected by it.

Alpine's [gcompat](https://git.adelielinux.org/adelie/gcompat) package can also run glibc programs, but it is not a good fit here: in our testing, the configurator intermittently crashed or hung with it.

When launching Java, the native launcher also adds the Java installation's library directories to the `LD_LIBRARY_PATH`, and then re-executes itself so that the change takes effect. OpenJDK's own `java` program does the same on musl-based systems, because otherwise Java's native libraries would fail to find `libjvm.so`.

#### Configuration

On Linux, the hint `LIBC:GLIBC` or `LIBC:MUSL` is set accordingly, which you can use in your TOML configuration like any other hint. Java and Python installations built for the wrong C library are skipped. Musl-based runtimes can be bundled with your application in `java/linux-musl-<arch>` and `python/linux-musl-<arch>`.

Note that any native libraries used by your application must support musl, too.

#### Licensing

The libraries in `jaunch/glibc-<arch>` are unmodified binaries from Debian 12. The glibc libraries are licensed under the LGPL; see the `COPYRIGHT` file in that folder. `libgcc_s.so.1` is licensed under the GPL with the [GCC Runtime Library Exception](https://www.gnu.org/licenses/gcc-exception-3.1.html). The corresponding source code is available from Debian: [glibc](https://snapshot.debian.org/package/glibc/2.36-9%2Bdeb12u15/), [gcc-12](https://snapshot.debian.org/package/gcc-12/12.2.0-14%2Bdeb12u1/).

### XInitThreads

On systems running the [X Window System](https://www.x.org/), it might be necessary to [invoke the `XInitThreads()` function](https://tronche.com/gui/x/xlib/display/threads.html) before interacting with the display across multiple threads, for example when using OpenGL or Xlib for window management.

To accommodate this (admittedly niche) use case, Jaunch provides an `INIT_THREADS` directive, which calls Jaunch's `init_threads()` function, which on Linux invokes `XInitThreads()`. For other operating systems, `init_threads()` is currently a no-op.

The `INIT_THREADS` directive was originally included in Jaunch for one specific reason: to support the [sciview](https://imagej.net/plugins/sciview) plugin in [Fiji](https://fiji.sc/). The sciview plugin is built on the [scenery](https://imagej.net/libs/scenery) rendering library, which previously had an OpenGL backend, thus requiring an `XInitThreads()` call for multithreaded visualization to work. More recently, scenery dropped its OpenGL backend in favor of a Vulkan-based one, so the `XInitThreads()` call might not be necessary anymore for sciview and scenery. But Fiji has [other](https://imagej.net/plugins/3d-viewer) [plugins](https://imagej.net/plugins/volume-calculator) that still utilize OpenGL, and other applications might potentially need it as well, so Jaunch retains the `INIT_THREADS` feature.
