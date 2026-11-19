package com.medos.mobile.ui.screens

import androidx.compose.runtime.Composable
import com.medos.mobile.data.CalcCategory
import com.medos.mobile.data.Source
import com.medos.mobile.ui.Feature
import com.medos.mobile.ui.theme.Med
import com.medos.mobile.ui.theme.Tone

@Composable fun Source.tone(): Tone = Med.extras.let {
    when (this) { Source.UpToDate -> it.green; Source.Drugs -> it.violet; Source.Calculators -> it.teal; Source.QBank -> it.amber; Source.Glossary -> it.rose; Source.Library -> it.blue }
}
@Composable fun CalcCategory.tone(): Tone = Med.extras.let {
    when (this) { CalcCategory.BodyMetrics -> it.teal; CalcCategory.Renal -> it.violet; CalcCategory.AcidBase -> it.green }
}
@Composable fun Feature.tone(): Tone = Med.extras.let {
    when (this) {
        Feature.Home, Feature.Search, Feature.Clinical, Feature.Calculators -> it.teal
        Feature.Library, Feature.Diseases -> it.blue
        Feature.QBank -> it.amber
        Feature.Acls -> it.rose
        Feature.Drugs, Feature.Dose -> it.violet
        Feature.Glossary -> it.green
    }
}
