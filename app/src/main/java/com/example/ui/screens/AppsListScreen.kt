package com.example.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Sort
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.model.AppFilter
import com.example.model.AppListLoadState
import com.example.model.AppSortOrder
import com.example.model.AppStats
import com.example.model.InstalledAppInfo
import com.example.ui.components.BatchSelectionDock
import com.example.ui.components.HeroInventoryBanner
import com.example.ui.components.InstalledAppCard

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppsListScreen(
    loadState: AppListLoadState,
    filteredApps: List<InstalledAppInfo>,
    stats: AppStats,
    exportsCount: Int,
    isRefreshing: Boolean,
    searchQuery: String,
    activeFilter: AppFilter,
    sortOrder: AppSortOrder,
    isSelectionMode: Boolean,
    selectedPackageNames: Set<String>,
    inspectedPackageName: String?,
    loadIcon: suspend (String) -> Bitmap?,
    getCachedIcon: (String) -> Bitmap?,
    onSearchChange: (String) -> Unit,
    onFilterChange: (AppFilter) -> Unit,
    onSortChange: (AppSortOrder) -> Unit,
    onRefresh: () -> Unit,
    onToggleSelectionMode: () -> Unit,
    onSelectAllVisible: () -> Unit,
    onClearSelection: () -> Unit,
    onAppClick: (InstalledAppInfo) -> Unit,
    onAppLongClick: (InstalledAppInfo) -> Unit,
    onQuickShare: (InstalledAppInfo) -> Unit,
    onBatchShareZip: () -> Unit,
    onBatchSendWeb: () -> Unit,
    onBatchShareDirect: () -> Unit,
    onBatchSaveToDevice: () -> Unit,
    onOpenExports: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focusManager = LocalFocusManager.current
    var sortMenuExpanded by remember { mutableStateOf(false) }

    val selectedBytes = remember(filteredApps, selectedPackageNames, loadState) {
        val all = (loadState as? AppListLoadState.Ready)?.apps.orEmpty()
        all.filter { it.packageName in selectedPackageNames }.sumOf { it.totalSizeBytes }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Clean Swiss-utility top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isSelectionMode) {
                            "${selectedPackageNames.size} Selected"
                        } else {
                            "ShareAPK"
                        },
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = if (isSelectionMode) {
                            "Tap apps to include in bundle"
                        } else {
                            "Export & share installed apps anywhere"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (isSelectionMode) {
                        IconButton(
                            onClick = onSelectAllVisible,
                            modifier = Modifier.testTag("select_all_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SelectAll,
                                contentDescription = "Select all visible apps",
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                        IconButton(
                            onClick = onClearSelection,
                            modifier = Modifier.testTag("exit_selection_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Exit selection mode",
                            )
                        }
                    } else {
                        IconButton(
                            onClick = onToggleSelectionMode,
                            modifier = Modifier.testTag("enter_selection_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Checklist,
                                contentDescription = "Select multiple apps",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Box {
                            IconButton(
                                onClick = { sortMenuExpanded = true },
                                modifier = Modifier.testTag("sort_menu_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Sort,
                                    contentDescription = "Sort apps",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            DropdownMenu(
                                expanded = sortMenuExpanded,
                                onDismissRequest = { sortMenuExpanded = false },
                            ) {
                                AppSortOrder.entries.forEach { option ->
                                    DropdownMenuItem(
                                        text = { Text(option.label) },
                                        onClick = {
                                            onSortChange(option)
                                            sortMenuExpanded = false
                                        },
                                        trailingIcon = {
                                            if (option == sortOrder) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Check,
                                                    contentDescription = "Active sort",
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                            }
                                        },
                                    )
                                }
                            }
                        }
                        IconButton(
                            onClick = onRefresh,
                            modifier = Modifier.testTag("refresh_apps_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = "Refresh app list",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            when (loadState) {
                AppListLoadState.Loading -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                            Text(
                                text = "Scanning installed apps…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                is AppListLoadState.Error -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                text = "Could not load apps",
                                style = MaterialTheme.typography.titleLarge,
                            )
                            Text(
                                text = loadState.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                            Button(onClick = onRefresh) {
                                Text("Try Again")
                            }
                        }
                    }
                }

                is AppListLoadState.Ready -> {
                    PullToRefreshBox(
                        isRefreshing = isRefreshing,
                        onRefresh = onRefresh,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("apps_lazy_list"),
                            contentPadding = PaddingValues(
                                start = 16.dp,
                                end = 16.dp,
                                top = 8.dp,
                                bottom = if (isSelectionMode) 152.dp else 24.dp,
                            ),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            item(key = "hero_banner") {
                                HeroInventoryBanner(
                                    stats = stats,
                                    exportsCount = exportsCount,
                                    onOpenExports = onOpenExports,
                                )
                            }

                            item(key = "search_field") {
                                OutlinedTextField(
                                    value = searchQuery,
                                    onValueChange = onSearchChange,
                                    placeholder = {
                                        Text(
                                            text = "Search apps or package name",
                                            maxLines = 1,
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.Search,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    },
                                    trailingIcon = {
                                        if (searchQuery.isNotEmpty()) {
                                            IconButton(
                                                onClick = { onSearchChange("") },
                                                modifier = Modifier.testTag("clear_search_button"),
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Close,
                                                    contentDescription = "Clear search",
                                                )
                                            }
                                        }
                                    },
                                    singleLine = true,
                                    shape = RoundedCornerShape(16.dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                                    ),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                    keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 4.dp)
                                        .testTag("search_apps_input"),
                                )
                            }

                            item(key = "filter_chips") {
                                LazyRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    contentPadding = PaddingValues(vertical = 2.dp),
                                ) {
                                    items(AppFilter.entries, key = { it.name }) { filter ->
                                        val selected = activeFilter == filter
                                        FilterChip(
                                            selected = selected,
                                            onClick = { onFilterChange(filter) },
                                            label = { Text(filter.label) },
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                            ),
                                            modifier = Modifier.testTag("filter_chip_${filter.name.lowercase()}"),
                                        )
                                    }
                                }
                            }

                            item(key = "result_count_header") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 4.dp, vertical = 2.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "${filteredApps.size} app${if (filteredApps.size == 1) "" else "s"} · ${sortOrder.label}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    if (!isSelectionMode && filteredApps.isNotEmpty()) {
                                        TextButton(
                                            onClick = onToggleSelectionMode,
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                        ) {
                                            Text("Select")
                                        }
                                    }
                                }
                            }

                            if (filteredApps.isEmpty()) {
                                item(key = "empty_search") {
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 18.dp),
                                        shape = MaterialTheme.shapes.large,
                                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(28.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.SearchOff,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.outline,
                                                modifier = Modifier.size(36.dp),
                                            )
                                            Text(
                                                text = "No matching apps",
                                                style = MaterialTheme.typography.titleMedium,
                                            )
                                            Text(
                                                text = "Try a different keyword or switch the active filter chip.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                textAlign = TextAlign.Center,
                                            )
                                            Spacer(Modifier.height(4.dp))
                                            TextButton(
                                                onClick = {
                                                    onSearchChange("")
                                                    onFilterChange(AppFilter.ALL)
                                                }
                                            ) {
                                                Text("Show All Apps")
                                            }
                                        }
                                    }
                                }
                            } else {
                                items(
                                    items = filteredApps,
                                    key = { it.packageName },
                                ) { app ->
                                    InstalledAppCard(
                                        app = app,
                                        isSelected = app.packageName in selectedPackageNames,
                                        isSelectionMode = isSelectionMode,
                                        isInspected = app.packageName == inspectedPackageName,
                                        loadIcon = loadIcon,
                                        getCachedIcon = getCachedIcon,
                                        onClick = { onAppClick(app) },
                                        onLongClick = { onAppLongClick(app) },
                                        onQuickShare = { onQuickShare(app) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        BatchSelectionDock(
            visible = isSelectionMode,
            selectedCount = selectedPackageNames.size,
            totalBytes = selectedBytes,
            onShareZip = onBatchShareZip,
            onSendWeb = onBatchSendWeb,
            onShareDirect = onBatchShareDirect,
            onSaveToDevice = onBatchSaveToDevice,
            onClear = onClearSelection,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}
