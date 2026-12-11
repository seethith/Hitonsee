package com.par9uet.jm.ui.screens

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.par9uet.jm.security.BiometricAuthHelper
import com.par9uet.jm.ui.components.CommonScaffold
import com.par9uet.jm.ui.viewModel.AppLockSettingViewModel
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun AppLockSettingScreen(
    viewModel: AppLockSettingViewModel = koinViewModel(),
) {
    val context = LocalContext.current
    val appLock by viewModel.appLock.collectAsState()

    CommonScaffold(title = "应用锁") { topContentPadding, bottomContentPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                top = topContentPadding + 16.dp,
                end = 16.dp,
                bottom = bottomContentPadding + 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Fingerprint,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(26.dp),
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = "系统生物识别锁",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = "使用手机指纹、面容或系统锁屏密码解锁，无需额外记忆密码",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = appLock.enabled,
                            onCheckedChange = { target ->
                                if (!BiometricAuthHelper.canAuthenticate(context)) {
                                    Toast.makeText(
                                        context,
                                        BiometricAuthHelper.unavailableReason(context),
                                        Toast.LENGTH_LONG,
                                    ).show()
                                    return@Switch
                                }
                                BiometricAuthHelper.authenticate(
                                    context = context,
                                    title = if (target) "开启应用锁" else "关闭应用锁",
                                    subtitle = "验证系统指纹、面容或锁屏密码以确认操作",
                                    onSuccess = { viewModel.setBiometricAppLockEnabled(target) },
                                    onError = { msg ->
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                    },
                                )
                            },
                        )
                    }
                }
            }
        }
    }
}
