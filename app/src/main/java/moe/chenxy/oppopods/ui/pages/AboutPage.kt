package moe.chenxy.oppopods.ui.pages

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import moe.chenxy.oppopods.R
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.SmallTitle
import moe.chenxy.oppopods.ui.components.AppearanceCard

private fun Context.openUrl(url: String) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
        if (this@openUrl !is Activity) {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
    startActivity(intent)
}

@Composable
fun AboutPage(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
) {
    val context = LocalContext.current

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            top = contentPadding.calculateTopPadding() + 12.dp,
            bottom = contentPadding.calculateBottomPadding() + 12.dp,
            start = 12.dp,
            end = 12.dp
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            SmallTitle(text = stringResource(R.string.credits))
            AppearanceCard {
                BasicComponent(
                    title = "OppoPods-Enhanced",
                    summary = "by 1812z — https://github.com/1812z/OppoPods",
                    onClick = {
                        context.openUrl("https://github.com/1812z/OppoPods")
                    }
                )
                BasicComponent(
                    title = "OppoPods",
                    summary = "by Leaf-lsgtky — https://github.com/Leaf-lsgtky/OppoPods",
                    onClick = {
                        context.openUrl("https://github.com/Leaf-lsgtky/OppoPods")
                    }
                )
                BasicComponent(
                    title = "HyperPods",
                    summary = "by Art-Chen — https://github.com/Art-Chen/HyperPods",
                    onClick = {
                        context.openUrl("https://github.com/Art-Chen/HyperPods")
                    }
                )
                BasicComponent(
                    title = "OPPOLeaConnect",
                    summary = "by Leaf-lsgtky — https://github.com/Leaf-lsgtky/OPPOLeaConnect",
                    onClick = {
                        context.openUrl("https://github.com/Leaf-lsgtky/OPPOLeaConnect")
                    }
                )
                BasicComponent(
                    title = "Miuix",
                    summary = "by YuKongA — https://github.com/YuKongA/miuix",
                    onClick = {
                        context.openUrl("https://github.com/YuKongA/miuix")
                    }
                )
                BasicComponent(
                    title = "HyperIsland",
                    summary = stringResource(R.string.credits_hyperisland_summary),
                )
            }
        }
    }
}
