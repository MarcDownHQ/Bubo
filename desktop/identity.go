package main

import (
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/sha256"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/binary"
	"encoding/hex"
	"encoding/json"
	"encoding/pem"
	"errors"
	"fmt"
	"io/fs"
	"math/big"
	"os"
	"path/filepath"
	"sort"
	"sync"
	"time"
)

type tv struct {
	Fingerprint string `json:"fingerprint"`
	Name        string `json:"name"`
	Address     string `json:"address"`
}

func (t tv) id() string { return t.Fingerprint[:16] }

type store struct {
	folder      string
	certificate tls.Certificate
	fingerprint string

	lock sync.Mutex
	tvs  map[string]tv
}

func openStore(folder string) (*store, error) {
	if err := os.MkdirAll(folder, 0o700); err != nil {
		return nil, err
	}
	s := &store{folder: folder, tvs: map[string]tv{}}
	file := filepath.Join(folder, "identity.pem")
	text, err := os.ReadFile(file)
	if errors.Is(err, fs.ErrNotExist) {
		text, err = createIdentity()
		if err == nil {
			err = replace(file, text)
		}
	}
	if err != nil {
		return nil, err
	}
	if s.certificate, err = tls.X509KeyPair(text, text); err != nil {
		return nil, err
	}
	s.fingerprint = fingerprint(s.certificate.Certificate[0])
	saved, err := os.ReadFile(filepath.Join(folder, "tvs.json"))
	if err == nil {
		err = json.Unmarshal(saved, &s.tvs)
	} else if errors.Is(err, fs.ErrNotExist) {
		err = nil
	}
	for key := range s.tvs {
		if len(key) != 64 || s.tvs[key].Fingerprint != key {
			delete(s.tvs, key)
		}
	}
	return s, err
}

func createIdentity() ([]byte, error) {
	key, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		return nil, err
	}
	serial, err := rand.Int(rand.Reader, new(big.Int).Lsh(big.NewInt(1), 120))
	if err != nil {
		return nil, err
	}
	template := x509.Certificate{SerialNumber: serial, Subject: pkix.Name{CommonName: "element-cast"},
		NotBefore: time.Unix(0, 0), NotAfter: time.Date(2099, 1, 1, 0, 0, 0, 0, time.UTC)}
	certificate, err := x509.CreateCertificate(rand.Reader, &template, &template, &key.PublicKey, key)
	if err != nil {
		return nil, err
	}
	private, err := x509.MarshalPKCS8PrivateKey(key)
	if err != nil {
		return nil, err
	}
	return append(pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: certificate}),
		pem.EncodeToMemory(&pem.Block{Type: "PRIVATE KEY", Bytes: private})...), nil
}

func replace(file string, content []byte) error {
	temporary, err := os.CreateTemp(filepath.Dir(file), ".new-*")
	if err != nil {
		return err
	}
	defer os.Remove(temporary.Name())
	if _, err = temporary.Write(content); err != nil {
		temporary.Close()
		return err
	}
	if err = temporary.Close(); err != nil {
		return err
	}
	return os.Rename(temporary.Name(), file)
}

func fingerprint(certificate []byte) string {
	sum := sha256.Sum256(certificate)
	return hex.EncodeToString(sum[:])
}

func (s *store) all() []tv {
	s.lock.Lock()
	defer s.lock.Unlock()
	list := make([]tv, 0, len(s.tvs))
	for _, each := range s.tvs {
		list = append(list, each)
	}
	sort.Slice(list, func(i, j int) bool { return list[i].Name < list[j].Name })
	return list
}

func (s *store) find(id string) (tv, bool) {
	for _, each := range s.all() {
		if each.id() == id {
			return each, true
		}
	}
	return tv{}, false
}

func (s *store) save(each tv) error {
	s.lock.Lock()
	defer s.lock.Unlock()
	s.tvs[each.Fingerprint] = each
	return s.flush()
}

func (s *store) forget(id string) error {
	each, ok := s.find(id)
	if !ok {
		return nil
	}
	s.lock.Lock()
	defer s.lock.Unlock()
	delete(s.tvs, each.Fingerprint)
	return s.flush()
}

func (s *store) flush() error {
	text, err := json.Marshal(s.tvs)
	if err != nil {
		return err
	}
	return replace(filepath.Join(s.folder, "tvs.json"), text)
}

func pairingCode(sender, receiver string, senderNonce, receiverNonce []byte) (string, error) {
	first, err := hex.DecodeString(sender)
	if err != nil {
		return "", err
	}
	second, err := hex.DecodeString(receiver)
	if err != nil {
		return "", err
	}
	sum := sha256.New()
	for _, part := range [][]byte{[]byte("element-cast pairing 1"), first, second, senderNonce, receiverNonce} {
		sum.Write(part)
	}
	return fmt.Sprintf("%06d", binary.BigEndian.Uint32(sum.Sum(nil))%1_000_000), nil
}
