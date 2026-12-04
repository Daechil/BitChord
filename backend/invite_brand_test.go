package main

import (
	"encoding/json"
	"io"
	"net/http"
	"strings"
	"testing"

	"github.com/KabirSinghBhatia/BitChord/backend/config"
)

func withInviteBrand(t *testing.T, name, pkg, download, lang string, prints []string) {
	t.Helper()
	old := []string{config.InviteAppName, config.InviteAppPackage, config.InviteDownloadURL, config.InviteLang}
	oldPrints := config.AssetLinksSHA256
	config.InviteAppName, config.InviteAppPackage, config.InviteDownloadURL, config.InviteLang = name, pkg, download, lang
	config.AssetLinksSHA256 = prints
	t.Cleanup(func() {
		config.InviteAppName, config.InviteAppPackage, config.InviteDownloadURL, config.InviteLang = old[0], old[1], old[2], old[3]
		config.AssetLinksSHA256 = oldPrints
	})
}

func TestInviteLandingBranded(t *testing.T) {
	ts := setupTestServer()
	defer ts.Close()
	withInviteBrand(t, "Griffin", "com.music.bitchord.ko", "https://github.com/Daechil/Griffin/releases", "ko", nil)

	p, err := store.Create()
	if err != nil {
		t.Fatalf("Party creation failed: %v", err)
	}
	res, err := http.Get(ts.URL + "/invite/" + p.Code)
	if err != nil {
		t.Fatal(err)
	}
	body, _ := io.ReadAll(res.Body)
	page := string(body)
	for _, want := range []string{
		`lang="ko"`, "Griffin에서 참여하기", "방 코드",
		"https://github.com/Daechil/Griffin/releases",
		";package=com.music.bitchord.ko;",
		"S.browser_fallback_url=https%3A%2F%2Fgithub.com%2FDaechil%2FGriffin%2Freleases",
	} {
		if !strings.Contains(page, want) {
			t.Errorf("invite page lacks %q", want)
		}
	}
	if strings.Contains(page, "BitChord") || strings.Contains(page, "kushagrasinghx") {
		t.Errorf("branded invite page still names upstream")
	}

	missing, _ := http.Get(ts.URL + "/invite/ZZZZZZ")
	gone, _ := io.ReadAll(missing.Body)
	if !strings.Contains(string(gone), "방을 찾을 수 없어요") {
		t.Errorf("not-found page is not in Korean")
	}
}

func TestInviteIntentWithoutPackageIsUnchanged(t *testing.T) {
	withInviteBrand(t, "BitChord", "", "https://example.com", "en", nil)
	got := inviteIntentURI("ABC123", "https://party.example.com")
	want := "intent://party/ABC123?server=https%3A%2F%2Fparty.example.com#Intent;scheme=bitchord;end"
	if got != want {
		t.Errorf("got %s, want %s", got, want)
	}
}

func TestAssetLinks(t *testing.T) {
	ts := setupTestServer()
	defer ts.Close()

	withInviteBrand(t, "Griffin", "", "https://example.com", "ko", []string{"aa:bb"})
	if res, _ := http.Get(ts.URL + "/.well-known/assetlinks.json"); res.StatusCode != http.StatusNotFound {
		t.Errorf("assetlinks without a package: got %d, want 404", res.StatusCode)
	}

	withInviteBrand(t, "Griffin", "com.music.bitchord.ko", "https://example.com", "ko", []string{"aa:bb"})
	res, err := http.Get(ts.URL + "/.well-known/assetlinks.json")
	if err != nil || res.StatusCode != http.StatusOK {
		t.Fatalf("assetlinks: %v %v", err, res)
	}
	var got []struct {
		Relation []string `json:"relation"`
		Target   struct {
			Namespace   string   `json:"namespace"`
			PackageName string   `json:"package_name"`
			Prints      []string `json:"sha256_cert_fingerprints"`
		} `json:"target"`
	}
	if err := json.NewDecoder(res.Body).Decode(&got); err != nil || len(got) != 1 {
		t.Fatalf("decode: %v %v", err, got)
	}
	if got[0].Target.PackageName != "com.music.bitchord.ko" || got[0].Target.Prints[0] != "AA:BB" ||
		got[0].Relation[0] != "delegate_permission/common.handle_all_urls" {
		t.Errorf("unexpected assetlinks: %+v", got[0])
	}
}
