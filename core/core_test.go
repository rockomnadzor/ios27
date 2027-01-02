package core

import (
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/json"
	"encoding/pem"
	"math/big"
	"os"
	"path/filepath"
	"testing"
	"time"

	"github.com/metacubex/mihomo/constant"
	"github.com/metacubex/mihomo/hub"
	"github.com/metacubex/mihomo/hub/executor"
)

const samples = "../app/build/samples/"

// ядро принимает всё, что собирает приложение
func TestConfigs(t *testing.T) {
	constant.SetHomeDir(t.TempDir())
	files, _ := filepath.Glob(samples + "config-*.json")
	if len(files) != 4 {
		t.Fatalf("образцов: %d", len(files))
	}
	for _, file := range files {
		data, err := os.ReadFile(file)
		if err != nil {
			t.Fatal(err)
		}
		parsed, err := executor.ParseWithBytes(data)
		if err != nil {
			t.Fatalf("%s: %v", file, err)
		}
		if _, ok := parsed.Proxies["PROXY"]; !ok {
			t.Fatalf("%s: нет сервера", file)
		}
	}
}

func certificate(t *testing.T) (string, string) {
	key, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	template := &x509.Certificate{
		SerialNumber: big.NewInt(1), Subject: pkix.Name{CommonName: "test.local"}, DNSNames: []string{"test.local"},
		NotBefore: time.Now().Add(-time.Hour), NotAfter: time.Now().Add(time.Hour),
	}
	der, err := x509.CreateCertificate(rand.Reader, template, template, &key.PublicKey, key)
	if err != nil {
		t.Fatal(err)
	}
	private, err := x509.MarshalECPrivateKey(key)
	if err != nil {
		t.Fatal(err)
	}
	return string(pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: der})),
		string(pem.EncodeToMemory(&pem.Block{Type: "EC PRIVATE KEY", Bytes: private}))
}

// настоящее соединение: серверы на этой же машине, клиент — из разобранных ссылок
func TestConnect(t *testing.T) {
	constant.SetHomeDir(t.TempDir())
	cert, key := certificate(t)
	id := "11111111-2222-3333-4444-555555555555"
	server, _ := json.Marshal(map[string]any{
		"mode": "direct",
		"listeners": []any{
			map[string]any{"name": "v", "type": "vless", "listen": "127.0.0.1", "port": 20001,
				"users": []any{map[string]any{"username": "a", "uuid": id, "flow": "xtls-rprx-vision"}},
				"reality-config": map[string]any{"dest": "www.microsoft.com:443", "private-key": "SMXKjlarLF9TeBbFTierStzrz_grnch9STBDYLvZ40o",
					"short-id": []string{"abcd"}, "server-names": []string{"www.microsoft.com"}}},
			map[string]any{"name": "t", "type": "trojan", "listen": "127.0.0.1", "port": 20002,
				"users":       []any{map[string]any{"username": "a", "password": "secret"}},
				"certificate": cert, "private-key": key},
			map[string]any{"name": "h", "type": "hysteria2", "listen": "127.0.0.1", "port": 20003,
				"users": map[string]string{"a": "secret"}, "obfs": "salamander", "obfs-password": "mask",
				"certificate": cert, "private-key": key},
		},
	})
	if err := hub.Parse(server); err != nil {
		t.Fatal(err)
	}
	defer executor.Shutdown()
	time.Sleep(time.Second)
	for _, name := range []string{"vless", "trojan", "hysteria2", "xray-vless", "xray-hysteria2"} {
		proxy, err := os.ReadFile(samples + "ping-" + name + ".json")
		if err != nil {
			t.Fatal(err)
		}
		delay, err := Ping(string(proxy))
		if err != nil {
			t.Errorf("%s: %v", name, err)
		} else {
			t.Logf("%s: %d мс", name, delay)
		}
	}
}
