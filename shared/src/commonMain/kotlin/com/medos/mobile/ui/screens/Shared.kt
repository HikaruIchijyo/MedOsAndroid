package com.medos.mobile.ui.screens

import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.*

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import com.medos.mobile.data.CalcCategory
import com.medos.mobile.data.Source
import com.medos.mobile.ui.Feature
import com.medos.mobile.ui.theme.Med
import com.medos.mobile.ui.theme.Tone

@Composable fun Source.tone(): Tone = Med.extras.let {
    when (this) { Source.UpToDate -> it.green; Source.Drugs -> it.violet; Source.Calculators -> it.teal; Source.QBank -> it.amber; Source.Glossary -> it.rose; Source.Library -> it.blue }
}

/** Stable icon per source, shared by search chips, result cards and category headers. */
fun Source.icon(): ImageVector = when (this) {
    Source.UpToDate -> Lucide.FileText
    Source.Drugs -> Lucide.Pill
    Source.Calculators -> Lucide.Calculator
    Source.QBank -> Lucide.CircleHelp
    Source.Glossary -> Lucide.BookOpen
    Source.Library -> Lucide.BookOpen
}
@Composable fun CalcCategory.tone(): Tone = Med.extras.let {
    when (this) {
        CalcCategory.BodyMetricsNutrition, CalcCategory.Conversions -> it.teal
        CalcCategory.Renal, CalcCategory.Pharmacokinetics -> it.blue
        CalcCategory.AcidBaseElectrolytes, CalcCategory.EndocrineMetabolic -> it.violet
        CalcCategory.Cardiology, CalcCategory.Neurology, CalcCategory.Toxicology -> it.rose
        CalcCategory.HematologyCoagulation, CalcCategory.CriticalCareEmergency, CalcCategory.Pulmonology -> it.amber
        CalcCategory.GastroHepatology, CalcCategory.InfectiousDisease, CalcCategory.ObstetricsNeonatology -> it.green
        CalcCategory.DosingInfusions, CalcCategory.Dental, CalcCategory.OrthopedicsBone -> it.violet
        CalcCategory.PediatricsGrowth, CalcCategory.GeneralOther -> it.blue
    }
}

/** A stable icon per calculator category, reused by the list cards and the category chips. */
fun CalcCategory.icon(): ImageVector = when (this) {
    CalcCategory.BodyMetricsNutrition -> Lucide.PersonStanding
    CalcCategory.Renal -> Lucide.Droplet
    CalcCategory.AcidBaseElectrolytes -> Lucide.FlaskConical
    CalcCategory.Cardiology -> Lucide.Activity
    CalcCategory.HematologyCoagulation -> Lucide.Heart
    CalcCategory.GastroHepatology -> Lucide.HeartPulse
    CalcCategory.Toxicology -> Lucide.TriangleAlert
    CalcCategory.CriticalCareEmergency -> Lucide.Siren
    CalcCategory.DosingInfusions -> Lucide.Syringe
    CalcCategory.Pharmacokinetics -> Lucide.Lightbulb
    CalcCategory.EndocrineMetabolic -> Lucide.FlaskConical
    CalcCategory.PediatricsGrowth -> Lucide.PersonStanding
    CalcCategory.Pulmonology -> Lucide.Activity
    CalcCategory.Neurology -> Lucide.Activity
    CalcCategory.InfectiousDisease -> Lucide.HeartPulse
    CalcCategory.ObstetricsNeonatology -> Lucide.Heart
    CalcCategory.Conversions -> Lucide.SlidersHorizontal
    CalcCategory.Dental -> Lucide.HeartPulse
    CalcCategory.OrthopedicsBone -> Lucide.PersonStanding
    CalcCategory.GeneralOther -> Lucide.Calculator
}
@Composable fun Feature.tone(): Tone = Med.extras.let {
    when (this) {
        Feature.Home, Feature.Search, Feature.Clinical, Feature.Calculators -> it.teal
        Feature.Library, Feature.Diseases, Feature.Ddx, Feature.Pathways, Feature.Anatomy3D, Feature.Tools -> it.blue
        Feature.QBank -> it.amber
        Feature.Flashcards -> it.violet
        Feature.Stats -> it.blue
        Feature.Acls -> it.rose
        Feature.Drugs, Feature.Dose -> it.violet
        Feature.Glossary -> it.green
    }
}
