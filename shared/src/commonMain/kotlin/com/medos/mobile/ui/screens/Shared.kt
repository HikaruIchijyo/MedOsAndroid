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
        CalcCategory.BodyMetrics, CalcCategory.Fluids -> it.teal
        CalcCategory.Renal, CalcCategory.Lipids -> it.blue
        CalcCategory.AcidBase, CalcCategory.Oncology -> it.violet
        CalcCategory.Cardiac, CalcCategory.Toxicology -> it.rose
        CalcCategory.Hematology, CalcCategory.CriticalCare -> it.amber
        CalcCategory.Hepatology, CalcCategory.Pharmacology -> it.green
    }
}

/** A stable icon per calculator category, reused by the list cards and the category chips. */
fun CalcCategory.icon(): ImageVector = when (this) {
    CalcCategory.BodyMetrics -> Icons.Rounded.Accessibility
    CalcCategory.Renal -> Icons.Rounded.WaterDrop
    CalcCategory.AcidBase -> Icons.Rounded.Science
    CalcCategory.Cardiac -> Icons.Rounded.MonitorHeart
    CalcCategory.Hematology -> Icons.Rounded.FavoriteBorder
    CalcCategory.Hepatology -> Icons.Rounded.HealthAndSafety
    CalcCategory.Toxicology -> Icons.Rounded.WarningAmber
    CalcCategory.Fluids -> Icons.Rounded.Tune
    CalcCategory.CriticalCare -> Icons.Rounded.Emergency
    CalcCategory.Oncology -> Icons.Rounded.Vaccines
    CalcCategory.Lipids -> Icons.Rounded.Insights
    CalcCategory.Pharmacology -> Icons.Rounded.Medication
}
@Composable fun Feature.tone(): Tone = Med.extras.let {
    when (this) {
        Feature.Home, Feature.Search, Feature.Clinical, Feature.Calculators -> it.teal
        Feature.Library, Feature.Diseases, Feature.Anatomy3D -> it.blue
        Feature.QBank -> it.amber
        Feature.Acls -> it.rose
        Feature.Drugs, Feature.Dose -> it.violet
        Feature.Glossary -> it.green
    }
}
