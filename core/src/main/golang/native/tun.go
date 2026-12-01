package main

//#include "bridge.h"
import "C"

import (
	"context"
	"io"
	"sync"
	"unsafe"

	"github.com/metacubex/mihomo/adapter/inbound"
	"golang.org/x/sync/semaphore"

	"cfa/native/app"
	"cfa/native/tun"
)

var rTunLock sync.Mutex
var rTun *remoteTun
var rootTun io.Closer

type remoteTun struct {
	closer   io.Closer
	callback unsafe.Pointer

	closed bool
	limit  *semaphore.Weighted
}

func (t *remoteTun) markSocket(fd int) {
	_ = t.limit.Acquire(context.Background(), 1)
	defer t.limit.Release(1)

	if t.closed {
		return
	}

	C.mark_socket(t.callback, C.int(fd))
}

func (t *remoteTun) querySocketUid(protocol int, source, target string) int {
	_ = t.limit.Acquire(context.Background(), 1)
	defer t.limit.Release(1)

	if t.closed {
		return -1
	}

	return int(C.query_socket_uid(t.callback, C.int(protocol), C.CString(source), C.CString(target)))
}

func (t *remoteTun) close() {
	_ = t.limit.Acquire(context.TODO(), 4)
	defer t.limit.Release(4)

	t.closed = true

	if t.closer != nil {
		_ = t.closer.Close()
	}

	app.ApplyTunContext(nil, nil)

	C.release_object(t.callback)
}

//export startTun
func startTun(fd C.int, stack, gateway, portal, dns C.c_string, callback unsafe.Pointer) C.int {
	rTunLock.Lock()
	defer rTunLock.Unlock()

	if rTun != nil {
		rTun.close()
		rTun = nil
	}

	f := int(fd)
	s := C.GoString(stack)
	g := C.GoString(gateway)
	p := C.GoString(portal)
	d := C.GoString(dns)

	remote := &remoteTun{callback: callback, closed: false, limit: semaphore.NewWeighted(4)}

	app.ApplyTunContext(remote.markSocket, remote.querySocketUid)

	closer, err := tun.Start(f, s, g, p, d, 9000)
	if err != nil {
		remote.close()

		return 1
	}

	remote.closer = closer

	rTun = remote

	return 0
}

//export stopTun
func stopTun() {
	rTunLock.Lock()
	defer rTunLock.Unlock()

	if rTun != nil {
		rTun.close()
		rTun = nil
	}
}

// Keep the Root listener independent of the Android VPN listener and its socket hooks.
//
//export startRootTun
func startRootTun(fd C.int, gateway C.c_string) *C.char {
	rTunLock.Lock()
	defer rTunLock.Unlock()

	if rootTun != nil {
		_ = rootTun.Close()
		rootTun = nil
	}

	listener, err := tun.Start(int(fd), "mips", C.GoString(gateway), "", "0.0.0.0", 1500,
		inbound.WithInName("DEFAULT-TUN"), tun.MarkSharedDevice, tun.RecordHotspotDestination)
	if err != nil {
		return C.CString(err.Error())
	}

	rootTun = listener
	return nil
}

//export stopRootTun
func stopRootTun() {
	rTunLock.Lock()
	defer rTunLock.Unlock()

	if rootTun != nil {
		_ = rootTun.Close()
		rootTun = nil
	}
}

//export setSharedDeviceRoutes
func setSharedDeviceRoutes(routes C.c_string) {
	tun.SetSharedDeviceRoutes(C.GoString(routes))
}

//export setHotspotNetworks
func setHotspotNetworks(addresses C.c_string) {
	tun.SetHotspotNetworks(C.GoString(addresses))
}

//export clearHotspotLog
func clearHotspotLog() {
	tun.ClearHotspotLog()
}

//export getHotspotLog
func getHotspotLog() *C.char {
	return C.CString(tun.HotspotLog())
}
