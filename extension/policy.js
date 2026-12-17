"use strict";
/*
 * LibreSDAT – co background propustí ke hostu.
 *
 * Původ požadavku určuje background z údajů Firefoxu o odesílateli portu, ne stránka.
 * Hostu jdou jen doložené operace protokolu ICAPKIService v doložené struktuře.
 * Funkce tady nemají vedlejší účinky, aby šly testovat mimo prohlížeč
 * (test/extension/policy.test.js).
 */

/** Jméno portu, kterým se content script připojuje k backgroundu. */
const PAGE_PORT_NAME = "libresdat-page";

/** Operace, které host obsluhuje (Host.dispatch). Ostatní se hostu vůbec nepošlou. */
const ALLOWED_FUNCTIONS = new Set([
  "InitHost", "LoadLibrary", "GetNativeHostVersion", "GetOsVersion", "GetHostErrorString",
  "IcsxInitializeLibrary", "IcsxFinalizeLibrary", "IcsxLogClear", "IcsxGetAbout", "IcsxGetErrorMessage",
  "IcsxCertificateLoadUserKeyStore", "IcsxCertificateLoadUserKeyStoreJSON",
  "IcsxCertificateLoadUserKeyStoreSN", "IcsxCertificateLoadAndListUserKeyStoreJSON",
  "IcsxCertificateEnumerateStore", "IcsxCertificateGetValue",
  "IcsxSignerSetCertificate", "IcsxSignerGetCertificate",
  "IcsxContentLoad", "IcsxContentLoadJSON", "IcsxContentLoadUpdate", "IcsxGetContent", "IcsxGetSignature",
  "IcsxXadesSignDetached", "IcsxXadesVerifyHashDetached",
]);

/** Kód chyby pro neobsluhovanou operaci, stejný jako vrací host (HostException.NOT_IMPLEMENTED). */
const ERR_NOT_IMPLEMENTED = 9002;

/**
 * Verze protokolu mezi rozšířením a hostem (úvodní zpráva libresdat-hello a zprávy po ní).
 * Rozšíření a host spolupracují, když mají stejnou verzi protokolu, i když jsou z různých
 * vydání. Zvýšit při každé změně zpráv, které by druhá strana nerozuměla, a při bezpečnostní
 * opravě, která se má vynutit i druhé straně (starší pak spolupráci odmítne); stejné číslo je
 * v hostu (Version.PROTOCOL), shodu hlídá test/extension/protocol.test.js.
 */
const LIBRESDAT_PROTOCOL = 1;

/** Odpověď hostu na úvodní zprávu: jen se stejnou verzí protokolu a s ok. */
function nativeHelloAccepted(m) {
  return isPlainObject(m) && m.type === "libresdat-hello" && m.ok === true
    && m.protocol === LIBRESDAT_PROTOCOL;
}

/**
 * Původ stránky za portem, nebo null, pokud port nesmí podpisové rozhraní používat:
 * jiné jméno portu, jiné rozšíření, jiný než hlavní rámec, nebo původ mimo seznam
 * (včetně jiného schématu a portu).
 */
function verifiedOrigin(port, extensionId, allowedOrigins) {
  if (!port || port.name !== PAGE_PORT_NAME) return null;
  const sender = port.sender;
  if (!sender || sender.id !== extensionId || !sender.tab || sender.frameId !== 0) return null;
  if (typeof sender.url !== "string") return null;
  let origin;
  try {
    origin = new URL(sender.url).origin;
  } catch (e) {
    return null;
  }
  return allowedOrigins.includes(origin) ? origin : null;
}

function isPlainObject(value) {
  return value !== null && typeof value === "object" && !Array.isArray(value);
}

function decodeB64(text) {
  const binary = atob(text);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
  return new TextDecoder("utf-8", { fatal: true }).decode(bytes);
}

function encodeB64(text) {
  const bytes = new TextEncoder().encode(text);
  let binary = "";
  for (let i = 0; i < bytes.length; i += 0x8000) {
    binary += String.fromCharCode.apply(null, bytes.subarray(i, i + 0x8000));
  }
  return btoa(binary);
}

/**
 * Rozhodne, co s jednou zprávou ze stránky:
 *   { action: "connect" | "version" | "cookie" }  vyřídí background sám,
 *   { action: "forward", message }                 poslat hostu message,
 *   { action: "reply", response }                  odpovědět stránce bez hostu (neznámá operace),
 *   { action: "drop", reason }                     zahodit.
 */
function classifyPageMessage(m) {
  if (!isPlainObject(m)) return { action: "drop", reason: "zpráva není objekt" };
  switch (m.type) {
    case "directive":
      if (m.content === "connectExtension") return { action: "connect" };
      if (m.content === "extensionVersion") return { action: "version" };
      if (m.purpose === "cookie") return { action: "cookie" };
      return { action: "drop", reason: "nepodporovaná direktiva" };
    case "confirm":
      // Potvrzení přijetí části odpovědi; host je nepotřebuje.
      return { action: "drop", reason: null };
    case "call":
      break;
    default:
      return { action: "drop", reason: "nepodporovaný typ zprávy" };
  }
  if (!(typeof m.id === "number" || typeof m.id === "string") || typeof m.content !== "string") {
    return { action: "drop", reason: "neplatná struktura zprávy call" };
  }
  let call;
  try {
    call = JSON.parse(decodeB64(m.content));
  } catch (e) {
    return { action: "drop", reason: "nečitelný obsah zprávy call" };
  }
  if (!isPlainObject(call) || !isPlainObject(call.function) || typeof call.function.name !== "string") {
    return { action: "drop", reason: "neplatná struktura zprávy call" };
  }
  if (call.function.inParamsVal !== undefined && !Array.isArray(call.function.inParamsVal)) {
    return { action: "drop", reason: "neplatné parametry zprávy call" };
  }
  if (!ALLOWED_FUNCTIONS.has(call.function.name)) {
    call.function.returnVal = ERR_NOT_IMPLEMENTED;
    call.function.outParamsVal = [];
    return {
      action: "reply",
      response: { type: "response", id: m.id, length: 1, number: 1, content: encodeB64(JSON.stringify(call)) },
    };
  }
  // Hostu jen položky, které čte; případné další položky stránky se nepředávají.
  return { action: "forward", message: { type: "call", id: m.id, content: m.content } };
}
