package com.barbieri.app

import com.barbieri.app.data.BarberSpec
import com.barbieri.app.data.BarberSpecTemplate
import com.barbieri.app.data.CatalogData
import com.barbieri.app.data.RefineRequestDto
import com.barbieri.app.data.StyleItem
import com.barbieri.app.data.TryOnModifiers
import com.barbieri.app.data.TryOnRequestDto
import com.barbieri.app.data.TryOnResponseDto
import com.barbieri.app.data.canRunTryOn
import com.barbieri.app.data.formatBarberSpecSummary
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BarbieriUnitTests {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun sampleStyle(id: String, keep: Boolean = false) = StyleItem(
        id = id,
        name = id,
        subtitle = "sub",
        category = "corto",
        description = "desc",
        barberSpec = BarberSpecTemplate("guia", "tip", "mant"),
        isKeepCurrent = keep
    )

    @Test
    fun canRunTryOn_blocksKeepBothWithoutModifiers() {
        val keepHair = sampleStyle("keep_hair", keep = true)
        val keepBeard = sampleStyle("keep_beard", keep = true)
        assertFalse(canRunTryOn(keepHair, keepBeard, TryOnModifiers()))
    }

    @Test
    fun canRunTryOn_allowsKeepBothWhenModifierActive() {
        val keepHair = sampleStyle("keep_hair", keep = true)
        val keepBeard = sampleStyle("keep_beard", keep = true)
        assertTrue(canRunTryOn(keepHair, keepBeard, TryOnModifiers(hairColor = "castano")))
        assertTrue(canRunTryOn(keepHair, keepBeard, TryOnModifiers(freeNote = "mas volumen")))
    }

    @Test
    fun canRunTryOn_allowsSingleChange() {
        val fade = sampleStyle("low_fade_textured", keep = false)
        val keepBeard = sampleStyle("keep_beard", keep = true)
        assertTrue(canRunTryOn(fade, keepBeard, TryOnModifiers()))
    }

    @Test
    fun modifiers_activeCountAndHasAnyActive() {
        val empty = TryOnModifiers()
        assertFalse(empty.hasAnyActive())
        assertEquals(0, empty.activeCount())

        val partial = TryOnModifiers(fadeType = "alto", freeNote = "limpiar cuello")
        assertTrue(partial.hasAnyActive())
        assertEquals(2, partial.activeCount())
    }

    @Test
    fun formatBarberSpecSummary_omitsDefaultsAndIncludesNotes() {
        val spec = BarberSpec(
            title = "French Crop + Barba Corta Perfilada",
            haircutName = "French Crop",
            beardName = "Barba Corta Perfilada",
            fadeLabel = "Alto",
            topLengthLabel = "Según el corte",
            hairColorLabel = "Natural",
            guardSuggestion = "Laterales 0.5 a 1.5",
            stylingTip = "Cera mate",
            maintenance = "Cada 2 semanas",
            notes = listOf("Contorno limpio")
        )
        val summary = formatBarberSpecSummary(spec)
        assertTrue(summary.contains("French Crop + Barba Corta Perfilada"))
        assertTrue(summary.contains("Degradado: Alto"))
        assertFalse(summary.contains("Largo superior:"))
        assertFalse(summary.contains("Tono:"))
        assertTrue(summary.contains("Contorno limpio"))
    }

    @Test
    fun dtoSerialization_roundTripsCleanly() {
        val req = TryOnRequestDto(
            photoBase64 = "abc123",
            haircutId = "mid_fade_crop",
            beardId = "short_boxed",
            modifiers = TryOnModifiers(fadeType = "skin")
        )
        val encoded = json.encodeToString(req)
        assertEquals(req, json.decodeFromString<TryOnRequestDto>(encoded))

        val refineReq = RefineRequestDto(
            previousInteractionId = "int_1",
            instruction = "Barba más corta",
            fallbackImageBase64 = "xyz"
        )
        val refineEncoded = json.encodeToString(refineReq)
        assertEquals(refineReq, json.decodeFromString<RefineRequestDto>(refineEncoded))

        val respJson = """
            {
              "interactionId": "int_2",
              "imageBase64": "img",
              "mimeType": "image/jpeg",
              "barberSpec": {
                "title": "Look",
                "haircutName": "Crop",
                "beardName": "Sombra",
                "fadeLabel": "Alto",
                "topLengthLabel": "Corto",
                "hairColorLabel": "Natural",
                "guardSuggestion": "#1-#2",
                "stylingTip": "Mate",
                "maintenance": "2 semanas",
                "notes": []
              }
            }
        """.trimIndent()
        val resp = json.decodeFromString<TryOnResponseDto>(respJson)
        assertEquals("int_2", resp.interactionId)
        assertEquals("Crop", resp.barberSpec.haircutName)
    }

    @Test
    fun catalogAsset_parsesAll14HaircutsAnd10Beards() {
        val candidates = listOf(
            File("../catalog/catalog.json"),
            File("../../catalog/catalog.json"),
            File("src/main/assets/catalog/catalog.json")
        )
        val file = candidates.first { it.exists() }
        val catalog = json.decodeFromString<CatalogData>(file.readText(Charsets.UTF_8))
        assertEquals(14, catalog.haircuts.size)
        assertEquals(10, catalog.beards.size)
        assertTrue(catalog.quickRefinements.isNotEmpty())
    }

    @Test
    fun healthResponse_deserializesCleanly() {
        val payload = """
            {
              "status": "ok",
              "service": "barbieri-colab-api",
              "model": "black-forest-labs/FLUX.2-klein-4B",
              "catalogVersion": "1.0.0"
            }
        """.trimIndent()
        val parsed = json.decodeFromString<com.barbieri.app.data.HealthResponseDto>(payload)
        assertEquals("ok", parsed.status)
        assertEquals("barbieri-colab-api", parsed.service)
        assertEquals("black-forest-labs/FLUX.2-klein-4B", parsed.model)
        assertEquals("1.0.0", parsed.catalogVersion)
    }
}
