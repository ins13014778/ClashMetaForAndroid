package main

//#include "bridge.h"
import "C"

import (
	"errors"
	"unsafe"

	"cfa/native/app"

	"github.com/metacubex/mihomo/listener"
	"github.com/metacubex/mihomo/log"
)

func openRemoteContent(url string) (int, error) {
	u := C.CString(url)
	e := (*C.char)(C.malloc(1024))

	log.Debugln("Open remote url: %s", url)

	defer C.free(unsafe.Pointer(e))

	fd := C.open_content(u, e, 1024)

	if fd < 0 {
		return -1, errors.New(C.GoString(e))
	}

	return int(fd), nil
}

//export notifyDnsChanged
func notifyDnsChanged(dnsList C.c_string) {
	d := C.GoString(dnsList)

	app.NotifyDnsChanged(d)
}

//export notifyInstalledAppsChanged
func notifyInstalledAppsChanged(uids C.c_string) {
	u := C.GoString(uids)

	app.NotifyInstallAppsChanged(u)
}

//export notifyTimeZoneChanged
func notifyTimeZoneChanged(name C.c_string, offset C.int) {
	app.NotifyTimeZoneChanged(C.GoString(name), int(offset))
}

//export queryConfiguration
func queryConfiguration() *C.char {
	ports := listener.GetPorts()
	response := struct {
		HTTP        int    `json:"httpPort"`
		SOCKS       int    `json:"socksPort"`
		Mixed       int    `json:"mixedPort"`
		Redir       int    `json:"redirectPort"`
		TProxy      int    `json:"tproxyPort"`
		AllowLan    bool   `json:"allowLan"`
		BindAddress string `json:"bindAddress"`
	}{ports.Port, ports.SocksPort, ports.MixedPort, ports.RedirPort, ports.TProxyPort, listener.AllowLan(), listener.BindAddress()}

	return marshalJson(response)
}

func init() {
	app.ApplyContentContext(openRemoteContent)
}
