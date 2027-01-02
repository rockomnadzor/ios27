// Package core — тонкая обёртка над mihomo для Android (gomobile).
package core

import (
	"context"
	"errors"
	"time"

	"github.com/metacubex/mihomo/adapter"
	"github.com/metacubex/mihomo/common/yaml"
	"github.com/metacubex/mihomo/constant"
	"github.com/metacubex/mihomo/hub"
	"github.com/metacubex/mihomo/hub/executor"
	"github.com/metacubex/mihomo/listener"
	LC "github.com/metacubex/mihomo/listener/config"
	"github.com/metacubex/mihomo/tunnel"
	"github.com/metacubex/mihomo/tunnel/statistic"
)

// Start запускает ядро с конфигом; дескриптор TUN записан в самом конфиге.
func Start(home string, config string) error {
	constant.SetHomeDir(home)
	if err := hub.Parse([]byte(config)); err != nil {
		return err
	}
	if !listener.LastTunConf.Enable {
		Stop()
		return errors.New("не удалось поднять туннель")
	}
	return nil
}

// Stop гасит туннель и соединения.
func Stop() {
	// ReCreateTun, а не Cleanup: иначе повторный запуск решит, что туннель не менялся
	listener.ReCreateTun(LC.Tun{}, tunnel.Tunnel)
	executor.Shutdown()
	statistic.DefaultManager.ResetStatistic()
}

// Up — скорость отдачи, байт в секунду.
func Up() int64 {
	up, _ := statistic.DefaultManager.Now()
	return up
}

// Down — скорость загрузки, байт в секунду.
func Down() int64 {
	_, down := statistic.DefaultManager.Now()
	return down
}

// Ping открывает страницу через один сервер и возвращает задержку в миллисекундах.
func Ping(proxy string) (int, error) {
	mapping := map[string]any{}
	if err := yaml.Unmarshal([]byte(proxy), &mapping); err != nil {
		return 0, err
	}
	node, err := adapter.ParseProxy(mapping)
	if err != nil {
		return 0, err
	}
	defer node.Close()
	ctx, cancel := context.WithTimeout(context.Background(), 8*time.Second)
	defer cancel()
	delay, err := node.URLTest(ctx, "https://www.gstatic.com/generate_204", nil)
	return int(delay), err
}
