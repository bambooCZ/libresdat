"use strict";
/*
 * LibreSDAT – nastavení sestavení.
 *
 * Vývojové sestavení (tools/dev-extension.sh) tento soubor nahradí vlastním: jiné jméno
 * hostu a navíc místní testovací stránka. Distribuční XPI obsahuje jen tohle.
 */

/** Jméno nativního hostu (~/.mozilla/native-messaging-hosts/<jméno>.json). */
const LIBRESDAT_HOST = "rocks.mrvik.libresdat";

/** Přesné původy stránek, které dostanou podpisové rozhraní. */
const SIGNING_ORIGINS = ["https://sdat.cnb.cz", "https://sdatt.cnb.cz"];
