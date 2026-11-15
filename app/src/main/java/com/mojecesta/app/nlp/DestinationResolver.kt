package com.mojecesta.app.nlp

import android.content.Context
import java.text.Normalizer

data class ResolvedDestination(
    val originalInput: String,
    val resolvedQuery: String,
    val matchedCategory: String?
)

class DestinationResolver(context: Context) {

    private val prefs = context.getSharedPreferences("mojecesta_custom_places", Context.MODE_PRIVATE)

    fun saveCustomPlace(key: String, address: String) {
        prefs.edit().putString(key.lowercase(), address.trim()).apply()
    }

    fun getCustomPlace(key: String): String {
        return prefs.getString(key.lowercase(), "") ?: ""
    }

    private val customPlaceForms = mapOf(
        "domu" to "domů",
        "domov" to "domů",
        "do prace" to "práce",
        "v praci" to "práce",
        "prace" to "práce",
        "na chatu" to "chata",
        "chata" to "chata",
        "na chalupu" to "chata"
    )

    private val contextualDictionary: List<Triple<List<String>, String, String>> = listOf(
        Triple(listOf("hlavni nadrazi", "hlavniho nadrazi", "hlavnim nadrazi", "hlavak", "na hlavak"), "Hlavní nádraží", "Doprava"),
        Triple(listOf("vlakove nadrazi", "vlakovemu nadrazi", "na vlak", "vlakac"), "Vlakové nádraží", "Doprava"),
        Triple(listOf("autobusove nadrazi", "autobusovemu nadrazi", "autobusak", "na autobusak"), "Autobusové nádraží", "Doprava"),
        Triple(listOf("nadrazi", "na nadrazi", "k nadrazi"), "Nádraží", "Doprava"),
        Triple(listOf("letiste", "na letiste", "k letisti"), "Letiště", "Doprava"),

        Triple(listOf("centrum", "do centra", "v centru", "stred mesta"), "Centrum", "Město a úřady"),
        Triple(listOf("hlavni namesti", "hlavnim namesti"), "Hlavní náměstí", "Město a úřady"),
        Triple(listOf("namesti", "na namesti", "k namesti"), "Náměstí", "Město a úřady"),
        Triple(listOf("radnice", "na radnici", "k radnici"), "Radnice", "Město a úřady"),
        Triple(listOf("mestsky urad", "na mestsky urad", "urad", "na urad"), "Městský úřad", "Město a úřady"),
        Triple(listOf("hlavni posta", "hlavni postu"), "Hlavní pošta", "Město a úřady"),
        Triple(listOf("posta", "na postu", "k poste"), "Pošta", "Město a úřady"),
        Triple(listOf("policie", "na policii", "sluzebna"), "Policie", "Město a úřady"),

        Triple(listOf("nemocnice", "do nemocnice", "v nemocnici", "k nemocnici"), "Nemocnice", "Zdraví a služby"),
        Triple(listOf("poliklinika", "na polikliniku", "v poliklinice"), "Poliklinika", "Zdraví a služby"),
        Triple(listOf("pohotovost", "na pohotovost", "lekarska pohotovost"), "Pohotovost", "Zdraví a služby"),
        Triple(listOf("lekarna", "do lekarny", "v lekarne"), "Lékárna", "Zdraví a služby"),
        Triple(listOf("obchodni centrum", "do obchodniho centra", "nakupni centrum", "obchodak"), "Obchodní centrum", "Zdraví a služby"),
        Triple(listOf("supermarket", "do supermarketu", "obchod", "potraviny"), "Supermarket", "Zdraví a služby"),

        Triple(listOf("zamek", "na zamek", "k zamku", "v zamku"), "Zámek", "Kultura a odpočinek"),
        Triple(listOf("hrad", "na hrad", "k hradu"), "Hrad", "Kultura a odpočinek"),
        Triple(listOf("zahrada", "do zahrady", "kvetna zahrada", "podzamecka zahrada"), "Zahrada", "Kultura a odpočinek"),
        Triple(listOf("park", "do parku", "v parku"), "Park", "Kultura a odpočinek"),
        Triple(listOf("kino", "do kina", "v kine"), "Kino", "Kultura a odpočinek"),
        Triple(listOf("divadlo", "do divadla", "v divadle"), "Divadlo", "Kultura a odpočinek"),
        Triple(listOf("koupaliste", "na koupaliste"), "Koupaliště", "Kultura a odpočinek"),
        Triple(listOf("bazen", "do bazenu", "na bazen", "plavecky bazen"), "Bazén", "Kultura a odpočinek"),
        Triple(listOf("stadion", "na stadion", "zimni stadion", "fotbalovy stadion"), "Stadion", "Kultura a odpočinek")
    )

    fun resolve(rawInput: String, currentCity: String): ResolvedDestination {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return ResolvedDestination(rawInput, "", null)
        }

        val normalized = normalizeText(trimmed)
            .removePrefix("jed ")
            .removePrefix("chci jet ")
            .removePrefix("naviguj ")
            .removePrefix("trasa ")
            .trim()

        for ((trigger, canonicalKey) in customPlaceForms) {
            if (normalized == trigger || normalized.endsWith(" $trigger")) {
                val savedAddr = getCustomPlace(canonicalKey)
                if (savedAddr.isNotBlank()) {
                    return ResolvedDestination(
                        originalInput = trimmed,
                        resolvedQuery = savedAddr,
                        matchedCategory = "Vlastní místo ($canonicalKey)"
                    )
                }
            }
        }

        for ((variants, baseName, category) in contextualDictionary) {
            val matched = variants.any { variant ->
                normalized == variant ||
                    normalized == "do $variant" ||
                    normalized == "na $variant" ||
                    normalized == "k $variant" ||
                    normalized == "ke $variant"
            }
            if (matched) {
                val queryWithCity = if (currentCity.isNotBlank()) {
                    "$baseName, $currentCity"
                } else {
                    baseName
                }
                return ResolvedDestination(
                    originalInput = trimmed,
                    resolvedQuery = queryWithCity,
                    matchedCategory = "$category → $baseName"
                )
            }
        }

        val finalQuery = if (!trimmed.contains(",") && currentCity.isNotBlank() && trimmed.split(" ").size <= 3) {
            "$trimmed, $currentCity"
        } else {
            trimmed
        }

        return ResolvedDestination(
            originalInput = trimmed,
            resolvedQuery = finalQuery,
            matchedCategory = null
        )
    }

    private fun normalizeText(input: String): String {
        val noDiacritics = Normalizer.normalize(input.lowercase(), Normalizer.Form.NFD)
            .replace("\\p{InCombiningDiacriticalMarks}+".toRegex(), "")
        return noDiacritics.replace("[^a-z0-9\\s]".toRegex(), " ")
            .replace("\\s+".toRegex(), " ")
            .trim()
    }
}
