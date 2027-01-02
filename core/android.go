//go:build android && cmfa

package core

import "github.com/metacubex/mihomo/dns"

// без этого ядро спрашивает адреса серверов у DNS по умолчанию из Китая
func init() {
	dns.UpdateSystemDNS([]string{"77.88.8.8:53", "8.8.8.8:53"})
}
