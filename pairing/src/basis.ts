/**
 * Was beide Fassungen der Schnittstelle gemeinsam brauchen: Antworten bauen, Eingaben
 * saeubern, Codes erzeugen.
 */

export interface Env {
    DB: D1Database;
    /**
     * Wie lange nach dem ersten Beitrag auf die uebrigen gewartet wird, in Millisekunden.
     * Nur fuer Tests gesetzt - im Betrieb gilt die Vorgabe.
     */
    SAMMEL_FRIST_MS?: string;
    /** Bremse fuers Eroeffnen - siehe [gebremst]. Fehlt sie (in Tests), wird nicht gebremst. */
    BREMSE_EROEFFNEN?: RateLimit;
    /** Bremse fuers Beitreten und Beisteuern - siehe [gebremst]. */
    BREMSE?: RateLimit;
}

/**
 * So lange laeuft eine Sitzung.
 *
 * Stuendlich wird geloescht, was abgelaufen ist (`crons` in wrangler.toml). Elf Stunden Laufzeit
 * und hoechstens eine bis zum Aufraeumen ergeben die zwoelf, die App und Datenschutzseite
 * versprechen - wer das eine aendert, aendert auch das andere.
 */
export const SITZUNG_STUNDEN = 11;

/**
 * Groesser wird keine Anfrage der App: Fuenfhundert Karten mit langen Adressen sind rund ein
 * halbes Megabyte. Ohne Grenze liesse sich der Dienst mit wenigen Anfragen lahmlegen.
 */
export const MAX_RUMPF_BYTES = 2 * 1024 * 1024;

/** Ohne I, O, 0 und 1 - die verwechselt man beim Abtippen. */
const CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
const CODE_LAENGE = 6;

export const MAX_TITEL_LAENGE = 200;
export const MAX_ADRESSE_LAENGE = 500;

export function jetzt(): number {
    return Date.now();
}

export function codeErzeugen(): string {
    const zufall = new Uint8Array(CODE_LAENGE);
    crypto.getRandomValues(zufall);
    return Array.from(zufall)
        .map((wert) => CODE_ALPHABET[wert % CODE_ALPHABET.length])
        .join("");
}

export function antwort(daten: unknown, status = 200): Response {
    return new Response(JSON.stringify(daten), {
        status,
        headers: { "content-type": "application/json; charset=utf-8" },
    });
}

export function fehler(grund: string, status: number): Response {
    return antwort({ fehler: grund }, status);
}

/**
 * Die Antwort, wenn App und Runde nicht dieselbe Fassung sprechen.
 *
 * Eine aeltere App kennt die neue Runde nicht (Lobby, gemeinsames Ziel, laufende Treffer)
 * und umgekehrt. Statt halb zu funktionieren, sagt der Dienst klar: bitte aktualisieren.
 */
export function veraltet(): Response {
    return fehler("app aktualisieren", 426);
}

/** Kuerzt und saeubert, was von aussen kommt - nichts wird ungeprueft gespeichert. */
export function text(wert: unknown, maxLaenge: number): string | null {
    if (typeof wert !== "string") return null;
    const sauber = wert.trim().slice(0, maxLaenge);
    return sauber.length > 0 ? sauber : null;
}

export function teilnehmerId(wert: unknown): string | null {
    const kennung = text(wert, 64);
    if (kennung === null) return null;
    // Nur harmlose Zeichen - die Kennung erzeugt das Geraet selbst.
    return /^[A-Za-z0-9_-]+$/.test(kennung) ? kennung : null;
}

export function ganzzahl(wert: unknown): number | null {
    return typeof wert === "number" && Number.isFinite(wert) ? Math.trunc(wert) : null;
}

/** Der Rumpf einer Anfrage ist groesser als erlaubt. Der Verteiler macht daraus eine 413. */
export class RumpfZuGross extends Error {}

/**
 * Liest den Rumpf als JSON-Objekt - `null`, wenn er keines ist.
 *
 * Gezaehlt wird beim Lesen: Die Laengenangabe im Kopf kann fehlen oder falsch sein.
 */
export async function rumpfLesen(request: Request): Promise<Record<string, unknown> | null> {
    if (Number(request.headers.get("content-length") ?? 0) > MAX_RUMPF_BYTES) throw new RumpfZuGross();
    if (request.body === null) return null;

    const leser = request.body.getReader();
    const zeichen = new TextDecoder();
    let gelesen = 0;
    let inhalt = "";
    for (;;) {
        const { done, value } = await leser.read();
        if (done) break;
        gelesen += value.byteLength;
        if (gelesen > MAX_RUMPF_BYTES) {
            await leser.cancel();
            throw new RumpfZuGross();
        }
        inhalt += zeichen.decode(value, { stream: true });
    }

    try {
        const rumpf: unknown = JSON.parse(inhalt + zeichen.decode());
        return rumpf !== null && typeof rumpf === "object" && !Array.isArray(rumpf)
            ? (rumpf as Record<string, unknown>)
            : null;
    } catch {
        return null;
    }
}

/**
 * Der Anschluss, von dem eine Anfrage kommt.
 *
 * Bei IPv6 nur die erste Haelfte der Adresse: Jeder Anschluss hat davon Milliarden, und wer sie
 * durchwechselt, liefe sonst an der Bremse vorbei.
 */
function anschluss(request: Request): string | null {
    const adresse = request.headers.get("cf-connecting-ip");
    if (adresse === null || !adresse.includes(":")) return adresse;

    const [vorn, hinten] = adresse.split("::").map((teil) => (teil === "" ? [] : teil.split(":")));
    const luecke = hinten === undefined ? 0 : Math.max(0, 8 - vorn.length - hinten.length);
    return [...vorn, ...Array<string>(luecke).fill("0"), ...(hinten ?? [])].slice(0, 4).join(":");
}

/**
 * Bremst, wer von einem Anschluss aus in der Minute viel zu oft dasselbe will.
 *
 * Gebremst wird nur, was viel schreibt oder Codes erraten liesse: eroeffnen, beitreten, Karten
 * beisteuern. Wischen und Nachfragen nie. Die Grenzen (wrangler.toml) liegen weit ueber dem, was
 * zwei Leute hinter demselben Anschluss samt allen Wiederholungen brauchen.
 *
 * Gezaehlt wird bei Cloudflare im Arbeitsspeicher, hoechstens eine Minute lang - die Adresse
 * landet in keiner Datenbank. Faellt die Bremse aus, faehrt der Dienst ohne sie weiter.
 */
export async function gebremst(
    bremse: RateLimit | undefined,
    request: Request,
    wofuer: string,
): Promise<Response | null> {
    const absender = anschluss(request);
    if (bremse === undefined || absender === null) return null;
    const { success } = await bremse.limit({ key: `${wofuer}:${absender}` }).catch(() => ({ success: true }));
    return success ? null : fehler("zu viele anfragen", 429);
}
