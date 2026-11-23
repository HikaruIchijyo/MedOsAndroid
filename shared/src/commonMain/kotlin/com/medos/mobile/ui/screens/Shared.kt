package com.medos.mobile.ui.screens

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Accessibility
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Calculate
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Emergency
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Medication
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Quiz
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Vaccines
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.WaterDrop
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
    Source.UpToDate -> Icons.Rounded.Description
    Source.Drugs -> Icons.Rounded.Medication
    Source.Calculators -> Icons.Rounded.Calculate
    Source.QBank -> Icons.Rounded.Quiz
    Source.Glossary -> Icons.Rounded.MenuBook
    Source.Library -> Icons.Rounded.AutoStories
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
    CalcCategory.BodyMetricsNutrition -> Icons.Rounded.Accessibility
    CalcCategory.Renal -> Icons.Rounded.WaterDrop
    CalcCategory.AcidBaseElectrolytes -> Icons.Rounded.Science
    CalcCategory.Cardiology -> Icons.Rounded.MonitorHeart
    CalcCategory.HematologyCoagulation -> Icons.Rounded.FavoriteBorder
    CalcCategory.GastroHepatology -> Icons.Rounded.HealthAndSafety
    CalcCategory.Toxicology -> Icons.Rounded.WarningAmber
    CalcCategory.CriticalCareEmergency -> Icons.Rounded.Emergency
    CalcCategory.DosingInfusions -> Icons.Rounded.Vaccines
    CalcCategory.Pharmacokinetics -> Icons.Rounded.Insights
    CalcCategory.EndocrineMetabolic -> Icons.Rounded.Science
    CalcCategory.PediatricsGrowth -> Icons.Rounded.Accessibility
    CalcCategory.Pulmonology -> Icons.Rounded.MonitorHeart
    CalcCategory.Neurology -> Icons.Rounded.MonitorHeart
    CalcCategory.InfectiousDisease -> Icons.Rounded.HealthAndSafety
    CalcCategory.ObstetricsNeonatology -> Icons.Rounded.FavoriteBorder
    CalcCategory.Conversions -> Icons.Rounded.Tune
    CalcCategory.Dental -> Icons.Rounded.HealthAndSafety
    CalcCategory.OrthopedicsBone -> Icons.Rounded.Accessibility
    CalcCategory.GeneralOther -> Icons.Rounded.Calculate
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
