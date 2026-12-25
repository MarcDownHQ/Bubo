package main

import (
	"context"
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"runtime"
)

const (
	hostName    = "org.elementcast.bridge"
	extensionID = "lnbekcaficdfkghlnghbbboehooncfgl"
)

var version = "dev"

func main() {
	if err := run(os.Args[1:]); err != nil {
		fmt.Fprintln(os.Stderr, "element-cast-bridge:", err)
		os.Exit(1)
	}
}

func run(arguments []string) error {
	command := ""
	if len(arguments) > 0 {
		command = arguments[0]
	}
	switch command {
	case "install":
		return install()
	case "uninstall":
		return uninstall()
	case "version":
		fmt.Println(version)
		return nil
	case "chrome-extension://" + extensionID + "/":
		return serve()
	}
	return fmt.Errorf("usage: element-cast-bridge install | uninstall | version\nThe browser starts it by itself after install")
}

func serve() error {
	folder := os.Getenv("ELEMENT_CAST_HOME")
	if folder == "" {
		base, err := os.UserConfigDir()
		if err != nil {
			return err
		}
		folder = filepath.Join(base, "element-cast")
	}
	opened, err := openStore(folder)
	if err != nil {
		return err
	}
	name, err := os.Hostname()
	if err != nil {
		name = "Computer"
	}
	return (&bridge{in: os.Stdin, out: os.Stdout, store: opened, name: name}).run(context.Background())
}

func manifestFolders() ([]string, error) {
	base, err := os.UserConfigDir()
	if err != nil {
		return nil, err
	}
	if runtime.GOOS == "darwin" {
		return []string{base + "/BraveSoftware/Brave-Browser", base + "/Google/Chrome", base + "/Chromium", base + "/Microsoft Edge"}, nil
	}
	return []string{base + "/BraveSoftware/Brave-Browser", base + "/chromium", base + "/google-chrome",
		base + "/microsoft-edge", base + "/vivaldi"}, nil
}

func install() error {
	self, err := os.Executable()
	if err != nil {
		return err
	}
	if self, err = filepath.EvalSymlinks(self); err != nil {
		return err
	}
	text, err := json.MarshalIndent(map[string]any{"name": hostName, "description": "Element Cast TV connection",
		"path": self, "type": "stdio", "allowed_origins": []string{"chrome-extension://" + extensionID + "/"}}, "", "  ")
	if err != nil {
		return err
	}
	folders, err := manifestFolders()
	if err != nil {
		return err
	}
	count := 0
	for _, folder := range folders {
		if _, err := os.Stat(folder); err != nil {
			continue
		}
		hosts := filepath.Join(folder, "NativeMessagingHosts")
		if err := os.MkdirAll(hosts, 0o755); err != nil {
			return err
		}
		file := filepath.Join(hosts, hostName+".json")
		if err := os.WriteFile(file, append(text, '\n'), 0o644); err != nil {
			return err
		}
		fmt.Println("Installed for", folder)
		count++
	}
	if count == 0 {
		return fmt.Errorf("no supported browser profile found")
	}
	return nil
}

func uninstall() error {
	folders, err := manifestFolders()
	if err != nil {
		return err
	}
	for _, folder := range folders {
		if err := os.Remove(filepath.Join(folder, "NativeMessagingHosts", hostName+".json")); err == nil {
			fmt.Println("Removed from", folder)
		}
	}
	return nil
}
