package com.fraggelabs.podde.core.designsystem.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.OfflinePin
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.fraggelabs.podde.R
import com.fraggelabs.podde.core.database.entity.DownloadStatus

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun DownloadStatusButton(
    status: DownloadStatus,
    liveProgress: Float?,
    onDownload: () -> Unit,
    onDeleteOrCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    when (status) {
        DownloadStatus.NOT_DOWNLOADED -> {
            IconButton(onClick = onDownload, modifier = modifier) {
                Icon(
                    imageVector = Icons.Rounded.DownloadForOffline,
                    contentDescription = stringResource(R.string.cd_download_episode),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        DownloadStatus.QUEUED -> {
            IconButton(onClick = onDeleteOrCancel, modifier = modifier) {
                Icon(
                    imageVector = Icons.Rounded.Schedule,
                    contentDescription = stringResource(R.string.cd_download_queued),
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
        DownloadStatus.DOWNLOADING -> {
            IconButton(onClick = onDeleteOrCancel, modifier = modifier) {
                Box(contentAlignment = Alignment.Center) {
                    if (liveProgress != null && liveProgress > 0f) {
                        CircularWavyProgressIndicator(
                            progress = { liveProgress.coerceIn(0f, 1f) },
                            modifier = Modifier.size(26.dp)
                        )
                    } else {
                        CircularWavyProgressIndicator(
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }
            }
        }
        DownloadStatus.DOWNLOADED -> {
            IconButton(onClick = onDeleteOrCancel, modifier = modifier) {
                Icon(
                    imageVector = Icons.Rounded.OfflinePin,
                    contentDescription = stringResource(R.string.cd_downloaded_locally),
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
        DownloadStatus.FAILED -> {
            IconButton(onClick = onDownload, modifier = modifier) {
                Icon(
                    imageVector = Icons.Rounded.ErrorOutline,
                    contentDescription = stringResource(R.string.cd_download_failed),
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}
