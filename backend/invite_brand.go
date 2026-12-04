package main

import (
	"encoding/json"
	"fmt"
	"net/http"
	"net/url"
	"strings"

	"github.com/KabirSinghBhatia/BitChord/backend/config"
)

// inviteTexts is the wording of the web invite page, per JAM_INVITE_LANG.
type inviteTexts struct {
	Lang, Title, Badge, Heading, Opening, CodeLabel, JoinButton string
	NotOpened, NoApp, DownloadLink                              string
	InactiveBadge, NotFound, NotFoundBody, NotFoundHint         string
}

func inviteTextsFor(lang, app string) inviteTexts {
	if lang == "ko" {
		return inviteTexts{
			Lang:          "ko",
			Title:         app + " 함께 듣기",
			Badge:         "함께 듣기 • %d명 참여 중",
			Heading:       "함께 들어요",
			Opening:       app + "을 열어 같은 음악을 실시간으로 들어요.",
			CodeLabel:     "방 코드",
			JoinButton:    app + "에서 참여하기",
			NotOpened:     "자동으로 열리지 않으면 위 버튼을 눌러 주세요.",
			NoApp:         app + "이 없으신가요?",
			DownloadLink:  "여기서 받을 수 있어요",
			InactiveBadge: "끝난 방",
			NotFound:      "방을 찾을 수 없어요",
			NotFoundBody:  "이 방은 끝났거나 이 서버에 없어요.",
			NotFoundHint:  "방장에게 새 초대 링크를 받아 주세요.",
		}
	}
	return inviteTexts{
		Lang:          "en",
		Title:         app + " Listen Together",
		Badge:         "Listen Together • %d in party",
		Heading:       "Join the Music Party",
		Opening:       "Opening " + app + " to sync playback in real time.",
		CodeLabel:     "Party Code",
		JoinButton:    "Join Party in " + app,
		NotOpened:     "Didn’t open automatically? Tap the button above.",
		NoApp:         "Don't have " + app + " yet?",
		DownloadLink:  "Download it here",
		InactiveBadge: "Party Inactive",
		NotFound:      "Party Not Found",
		NotFoundBody:  "This party code has expired or does not exist on this server.",
		NotFoundHint:  "Please ask the host for a new invite link or check your server configuration.",
	}
}

func currentInviteTexts() inviteTexts {
	return inviteTextsFor(config.InviteLang, config.InviteAppName)
}

// inviteIntentURI opens the party in the app. With JAM_APP_PACKAGE it names the
// package, so this app opens even when another app claims bitchord://, and a
// browser without it goes to the download page instead of the Play Store.
func inviteIntentURI(code, origin string) string {
	extra := ""
	if config.InviteAppPackage != "" {
		extra = ";package=" + config.InviteAppPackage +
			";S.browser_fallback_url=" + url.QueryEscape(config.InviteDownloadURL)
	}
	return fmt.Sprintf("intent://party/%s?server=%s#Intent;scheme=bitchord%s;end",
		url.PathEscape(code), url.QueryEscape(origin), extra)
}

// handleAssetLinks lets Android verify that this host's /invite links belong to
// JAM_APP_PACKAGE, so a tap opens the app directly. Fingerprints are public.
func handleAssetLinks(w http.ResponseWriter, r *http.Request) {
	if config.InviteAppPackage == "" || len(config.AssetLinksSHA256) == 0 {
		http.NotFound(w, r)
		return
	}
	prints := make([]string, 0, len(config.AssetLinksSHA256))
	for _, p := range config.AssetLinksSHA256 {
		prints = append(prints, strings.ToUpper(p))
	}
	body := []map[string]any{{
		"relation": []string{"delegate_permission/common.handle_all_urls"},
		"target": map[string]any{
			"namespace":                "android_app",
			"package_name":             config.InviteAppPackage,
			"sha256_cert_fingerprints": prints,
		},
	}}
	w.Header().Set("Content-Type", "application/json")
	w.Header().Set("Cache-Control", "public, max-age=3600")
	_ = json.NewEncoder(w).Encode(body)
}
