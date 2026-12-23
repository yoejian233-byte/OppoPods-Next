const components = new Set(["com.android.bluetooth", "com.xiaomi.bluetooth", "com.milink.service", "com.android.settings"]);
const hookGroups = new Set(["diagnostics", "connection", "leAudio", "battery", "statusBar", "a2dp", "lhdc",
    "miLink", "toast", "nativePopup"]);
const observations = new Set(["popupApiResolved", "popupFallback", "popupApiPending", "popupUiPending",
    "popupUiRegistered", "miLinkMaterialUtils", "miLinkHeadSetsDetail", "miLinkLiteCard"]);

const token = /^[A-Za-z0-9][A-Za-z0-9._+~-]{0,79}$/u;
const label = /^[\p{L}\p{N}][\p{L}\p{N} ._()+~-]{0,79}$/u;
const macLike = /(?:[0-9a-f]{2}[-.]){5}[0-9a-f]{2}|\b[0-9a-f]{12}\b/iu;

const object = value => value !== null && typeof value === "object" && !Array.isArray(value);
const exactKeys = (value, keys) => object(value) &&
    Object.keys(value).length === keys.length && keys.every(key => Object.hasOwn(value, key));
const text = (value, pattern) => value === null || typeof value === "string" &&
    pattern.test(value) && !/\s$/u.test(value) && !macLike.test(value);
const integer = (value, min, max = Number.MAX_SAFE_INTEGER) => Number.isSafeInteger(value) &&
    value >= min && value <= max;
const numberOrNull = (value, min, max) => value === null || integer(value, min, max);

const symbol = /^[A-Za-z_$][A-Za-z0-9_$]{0,127}$/u;
const owner = value => typeof value === "string" && value.length <= 128 &&
    value.split(".").every(part => symbol.test(part) && !/[^A-Za-z0-9_$]|[0-9a-f]{12}/iu.test(part));
const method = value => value === "<init>" || value === "<clinit>" ||
    (typeof value === "string" && !value.includes(".") && owner(value));
const app = "moe.chenxy.oppopods";
const operations = {
    app_crash: ["process"], app_native_crash: ["process"], app_anr: ["process"],
    app_error: ["compatibility_query"], hook_error: ["hook", "hook_paused", "hook_install"],
    control_error: ["rfcomm_connect", "rfcomm_read", "control_send", "control_unavailable", "control_rejected",
        "control_timeout", "control_readback_missing", "control_mismatch"],
};

function validDiagnostic(diagnostic) {
    if (!exactKeys(diagnostic, ["source", "process", "event"])) return false;
    const { source, process, event } = diagnostic;
    if (!exactKeys(event, ["kind", "at", "operation", "versionCode", "exception", "cause", "frames", "command", "status"]) ||
        typeof event.kind !== "string" || !Object.hasOwn(operations, event.kind) ||
        !operations[event.kind].includes(event.operation)) return false;
    const validSource = event.kind.startsWith("app_") ? source === app && process === "main" :
        components.has(source) && ["main", "ui", "other"].includes(process);
    return validSource && integer(event.at, 1) && integer(event.versionCode, 1, 2147483647) &&
        (event.exception === null || owner(event.exception)) && (event.cause === null || owner(event.cause)) &&
        Array.isArray(event.frames) && event.frames.length <= 8 && event.frames.every(frame =>
            exactKeys(frame, ["owner", "method", "line"]) && owner(frame.owner) && method(frame.method) &&
            integer(frame.line, -2, 1_000_000)) && numberOrNull(event.command, 0, 65535) &&
        numberOrNull(event.status, 0, 255);
}

function validReceipt(receipt) {
    return exactKeys(receipt, ["process", "runtimeState", "moduleVersion", "moduleVersionCode", "revision",
        "hookCounts", "observations"]) &&
        ["main", "ui", "other"].includes(receipt.process) &&
        ["unknown", "current", "reload_required"].includes(receipt.runtimeState) &&
        text(receipt.moduleVersion, token) && numberOrNull(receipt.moduleVersionCode, 0) &&
        (receipt.runtimeState === "unknown" ? receipt.revision === null :
            typeof receipt.revision === "string" && receipt.revision.length === 32 &&
                /^[a-f0-9]{32}$/.test(receipt.revision)) &&
        object(receipt.hookCounts) && Object.entries(receipt.hookCounts)
            .every(([name, count]) => hookGroups.has(name) && integer(count, 0, 9999)) &&
        Array.isArray(receipt.observations) && receipt.observations.length <= observations.size &&
        receipt.observations.every(value => observations.has(value));
}

function validComponent(component) {
    return exactKeys(component, ["packageName", "version", "versionCode", "inScope", "queryState", "receipts"]) &&
        components.has(component.packageName) && text(component.version, token) &&
        numberOrNull(component.versionCode, 0) && [true, false, null].includes(component.inScope) &&
        ["unsupported", "send_failed", "no_reply", "replied"].includes(component.queryState) &&
        Array.isArray(component.receipts) && component.receipts.length <= 4 &&
        (component.queryState === "replied" ? component.receipts.length > 0 : component.receipts.length === 0) &&
        component.receipts.every(validReceipt);
}

export function validReport(report) {
    const keys = ["schemaVersion", "appVersion", "appVersionCode", "manufacturer", "model", "rom",
        "androidSdk", "hyperOsMajor", "frameworkVersion", "frameworkApi", "bluetoothResponsive", "components"];
    if (report?.schemaVersion === 2) keys.push("diagnostics");
    return exactKeys(report, keys) && (report.schemaVersion === 1 || report.schemaVersion === 2 &&
        Array.isArray(report.diagnostics) && report.diagnostics.length <= 8 && report.diagnostics.every(validDiagnostic)) &&
        text(report.appVersion, token) && numberOrNull(report.appVersionCode, 0) &&
        text(report.manufacturer, label) && text(report.model, label) && text(report.rom, token) &&
        integer(report.androidSdk, 1, 999) && [null, 3, 4].includes(report.hyperOsMajor) &&
        text(report.frameworkVersion, token) && numberOrNull(report.frameworkApi, 1, 9999) &&
        typeof report.bluetoothResponsive === "boolean" && Array.isArray(report.components) &&
        report.components.length === components.size && report.components.every(validComponent) &&
        new Set(report.components.map(component => component.packageName)).size === components.size;
}
