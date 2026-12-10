//go:build android

package main

import "tailscale.com/net/netmon"

func updatePlatformDefaultRoute(defIf string, defGw string) {
	if defIf != "" {
		netmon.UpdateLastKnownDefaultRouteInterface(defIf)
	}
	if defGw != "" {
		netmon.UpdateLastKnownDefaultGateway(defGw)
	}
}
