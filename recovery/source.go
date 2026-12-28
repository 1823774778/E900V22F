package main

import "strings"

// No value from the network can change the partition set or local device paths.
func property(data []byte, name string) string {
	value := ""
	found := false
	for _, line := range strings.Split(string(data), "\n") {
		k, v, ok := strings.Cut(line, "=")
		if !ok || strings.TrimSpace(k) != name {
			continue
		}
		if found {
			return ""
		}
		found = true
		value = strings.TrimSpace(v)
	}
	return value
}

func eligible(props []byte, target int) error {
	expected := map[string]string{"ro.product.device": "p291_iptv", "ro.build.version.sdk": "28", "ro.build.fingerprint": fingerprint, "ro.e900v22f.channel": channel, "ro.e900v22f.recovery": recoveryHash}
	for k, v := range expected {
		if property(props, k) != v {
			return invalid("source firmware mismatch: " + k)
		}
	}
	current, err := parseBuild(property(props, "ro.e900v22f.build"))
	if err != nil || current >= target || target > 2100000000 {
		return invalid("not a forward upgrade")
	}
	return nil
}
