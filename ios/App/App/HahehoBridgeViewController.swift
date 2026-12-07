import Capacitor
import WebKit

/// The WebView screen, shared by all iOS apps (Haheho AI, Inpatient AI Agent, JHC).
///
/// The web config (server URL, base user agent "HahehoApp/x.y") comes from
/// capacitor.config.ts via `npx cap sync` and is the same for every app. The
/// only per-app difference is the Info.plist key `HahehoUserAgentTag` (from the
/// target's build setting HAHEHO_USER_AGENT_TAG), appended after the base user
/// agent so the server can tell the apps apart, e.g.
/// "... HahehoApp/0.1 HahehoInpatient". The "HahehoApp/" marker is always kept:
/// the server detects the native app by it.
///
/// An app's own start page (JHC: a unit sign-in link) comes from its own
/// capacitor.config.json (scripts/write-ios-app-configs.mjs). The offline page
/// reads it from window.HAHEHO_APP_START_URL so "Try again" goes back there.
class HahehoBridgeViewController: CAPBridgeViewController {
    override func capacitorDidLoad() {
        super.capacitorDidLoad()
        // Runs before the first page loads; user scripts apply to every later load.
        guard let url = bridge?.config.appStartServerURL.absoluteString,
              let data = try? JSONSerialization.data(withJSONObject: [url]),
              let json = String(data: data, encoding: .utf8) else { return }
        let script = WKUserScript(source: "window.HAHEHO_APP_START_URL = \(json)[0];",
                                  injectionTime: .atDocumentStart, forMainFrameOnly: true)
        webView?.configuration.userContentController.addUserScript(script)
    }

    override func instanceDescriptor() -> InstanceDescriptor {
        let descriptor = super.instanceDescriptor()
        let tag = (Bundle.main.object(forInfoDictionaryKey: "HahehoUserAgentTag") as? String ?? "")
            .trimmingCharacters(in: .whitespaces)
        if !tag.isEmpty {
            let base = descriptor.appendedUserAgentString ?? ""
            descriptor.appendedUserAgentString = base.isEmpty ? tag : "\(base) \(tag)"
        }
        return descriptor
    }
}
