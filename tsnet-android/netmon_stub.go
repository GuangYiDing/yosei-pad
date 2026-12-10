//go:build !android

package main

func updatePlatformDefaultRoute(defIf string, defGw string) {
	_, _ = defIf, defGw
}
