package com.barbieri.app.data

import kotlinx.serialization.Serializable

@Serializable
data class BarberSpecTemplate(
    val guardSuggestion: String,
    val stylingTip: String,
    val maintenance: String
)

@Serializable
data class StyleItem(
    val id: String,
    val name: String,
    val subtitle: String,
    val category: String,
    val description: String,
    val barberSpec: BarberSpecTemplate,
    val promptDescription: String = "",
    val studioPrompt: String = "",
    val hasGeneratedPortrait: Boolean = true,
    val isKeepCurrent: Boolean = false,
    val isCleanShaven: Boolean = false
) {
    val assetUri: String
        get() = "file:///android_asset/catalog/$id.webp"
}

@Serializable
data class CategoryOption(
    val id: String,
    val label: String
)

@Serializable
data class ModifierOption(
    val id: String,
    val label: String,
    val prompt: String = ""
)

@Serializable
data class CatalogData(
    val version: String,
    val haircuts: List<StyleItem>,
    val beards: List<StyleItem>,
    val hairCategories: List<CategoryOption>,
    val beardCategories: List<CategoryOption>,
    val fadeTypes: List<ModifierOption>,
    val topLengths: List<ModifierOption>,
    val hairColors: List<ModifierOption>,
    val quickRefinements: List<String>
)

@Serializable
data class TryOnModifiers(
    val fadeType: String = "ninguno",
    val topLength: String = "default",
    val hairColor: String = "natural",
    val freeNote: String = ""
) {
    fun hasAnyActive(): Boolean =
        fadeType != "ninguno" ||
            topLength != "default" ||
            hairColor != "natural" ||
            freeNote.isNotBlank()

    fun activeCount(): Int {
        var count = 0
        if (fadeType != "ninguno") count++
        if (topLength != "default") count++
        if (hairColor != "natural") count++
        if (freeNote.isNotBlank()) count++
        return count
    }
}

@Serializable
data class BarberSpec(
    val title: String,
    val haircutName: String,
    val beardName: String,
    val fadeLabel: String,
    val topLengthLabel: String,
    val hairColorLabel: String,
    val guardSuggestion: String,
    val stylingTip: String,
    val maintenance: String,
    val notes: List<String> = emptyList()
)

@Serializable
data class TryOnRequestDto(
    val photoBase64: String,
    val haircutId: String,
    val beardId: String,
    val modifiers: TryOnModifiers
)

@Serializable
data class TryOnResponseDto(
    val interactionId: String,
    val imageBase64: String,
    val mimeType: String,
    val barberSpec: BarberSpec
)

@Serializable
data class RefineRequestDto(
    val previousInteractionId: String? = null,
    val instruction: String,
    val fallbackImageBase64: String? = null
)

@Serializable
data class RefineResponseDto(
    val interactionId: String,
    val imageBase64: String,
    val mimeType: String
)

@Serializable
data class ApiErrorDto(
    val error: String = "unknown",
    val message: String = "Ocurrió un error al procesar la solicitud."
)

@Serializable
data class HealthResponseDto(
    val status: String,
    val service: String = "",
    val model: String = "",
    val catalogVersion: String = ""
)

fun canRunTryOn(
    haircut: StyleItem?,
    beard: StyleItem?,
    modifiers: TryOnModifiers
): Boolean {
    if (haircut == null || beard == null) return false
    return !(haircut.isKeepCurrent && beard.isKeepCurrent && !modifiers.hasAnyActive())
}

fun formatBarberSpecSummary(spec: BarberSpec): String = buildString {
    appendLine("Barbieri — Ficha técnica")
    appendLine(spec.title)
    appendLine("Cabello: ${spec.haircutName}")
    appendLine("Barba: ${spec.beardName}")
    if (spec.fadeLabel != "Según el corte") appendLine("Degradado: ${spec.fadeLabel}")
    if (spec.topLengthLabel != "Según el corte") appendLine("Largo superior: ${spec.topLengthLabel}")
    if (spec.hairColorLabel != "Natural") appendLine("Tono: ${spec.hairColorLabel}")
    appendLine("Guía para el barbero: ${spec.guardSuggestion}")
    if (spec.stylingTip.isNotBlank()) appendLine("Peinado: ${spec.stylingTip}")
    appendLine("Mantenimiento: ${spec.maintenance}")
    spec.notes.forEach { appendLine("• $it") }
}.trim()
