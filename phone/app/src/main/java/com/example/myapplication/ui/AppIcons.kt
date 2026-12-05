package com.example.myapplication.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.ui.graphics.vector.ImageVector
import com.example.myapplication.data.IconStyle
import com.composables.icons.lucide.Activity
import com.composables.icons.lucide.ArrowLeft
import com.composables.icons.lucide.Book
import com.composables.icons.lucide.Bookmark
import com.composables.icons.lucide.Bug
import com.composables.icons.lucide.Calculator
import com.composables.icons.lucide.Check
import com.composables.icons.lucide.ChevronDown
import com.composables.icons.lucide.ChevronLeft
import com.composables.icons.lucide.ChevronRight
import com.composables.icons.lucide.ChevronUp
import com.composables.icons.lucide.Circle
import com.composables.icons.lucide.CircleAlert
import com.composables.icons.lucide.CircleCheck
import com.composables.icons.lucide.CircleX
import com.composables.icons.lucide.Clock
import com.composables.icons.lucide.CloudUpload
import com.composables.icons.lucide.Copy
import com.composables.icons.lucide.Database
import com.composables.icons.lucide.Ellipsis
import com.composables.icons.lucide.EllipsisVertical
import com.composables.icons.lucide.Flag
import com.composables.icons.lucide.FlaskConical
import com.composables.icons.lucide.Folder
import com.composables.icons.lucide.FolderOpen
import com.composables.icons.lucide.FolderSearch
import com.composables.icons.lucide.FileText
import com.composables.icons.lucide.GraduationCap
import com.composables.icons.lucide.HardDrive
import com.composables.icons.lucide.HeartPulse
import com.composables.icons.lucide.History
import com.composables.icons.lucide.House
import com.composables.icons.lucide.Image
import com.composables.icons.lucide.Info
import com.composables.icons.lucide.LayoutGrid
import com.composables.icons.lucide.Library
import com.composables.icons.lucide.Lightbulb
import com.composables.icons.lucide.List
import com.composables.icons.lucide.ListFilter
import com.composables.icons.lucide.Lock
import com.composables.icons.lucide.LogOut
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Maximize
import com.composables.icons.lucide.Menu
import com.composables.icons.lucide.Minus
import com.composables.icons.lucide.Monitor
import com.composables.icons.lucide.Moon
import com.composables.icons.lucide.Network
import com.composables.icons.lucide.Newspaper
import com.composables.icons.lucide.Palette
import com.composables.icons.lucide.Pause
import com.composables.icons.lucide.Phone
import com.composables.icons.lucide.Pill
import com.composables.icons.lucide.Play
import com.composables.icons.lucide.Plus
import com.composables.icons.lucide.RefreshCw
import com.composables.icons.lucide.School
import com.composables.icons.lucide.ScrollText
import com.composables.icons.lucide.Search
import com.composables.icons.lucide.Settings
import com.composables.icons.lucide.ShieldCheck
import com.composables.icons.lucide.Stethoscope
import com.composables.icons.lucide.Sun
import com.composables.icons.lucide.Syringe
import com.composables.icons.lucide.Table
import com.composables.icons.lucide.Timer
import com.composables.icons.lucide.Trash2
import com.composables.icons.lucide.TriangleAlert
import com.composables.icons.lucide.Type
import com.composables.icons.lucide.Upload
import com.composables.icons.lucide.UserRound
import com.composables.icons.lucide.X

/** Semantic app icon keys. Every app-chrome icon resolves through [medosIcon]. */
enum class MedosIcon {
    Home,
    Search,
    Qbank,
    Clinical,
    More,
    Settings,
    Library,
    Modules,
    Logs,
    Calculator,
    Drug,
    Emergency,
    Back,
    Close,
    ChevronRight,
    Expand,
    Refresh,
    Lock,
    Upload,
    CloudUpload,
    History,
    Book,
    BookOpen,
    Folder,
    FolderOpen,
    FolderSearch,
    Hint,
    Mark,
    List,
    Play,
    Pause,
    Timer,
    Check,
    Warning,
    Info,
    Bug,
    Menu,
    News,
    Palette,
    Type,
    LayoutGrid,
    ListFilter,
    Sun,
    Moon,
    Monitor,
    User,
    Copy,
    Trash,
    Database,
    HardDrive,
    Shield,
    Logout,
    File,
    Syringe,
    Heart,
    Graduation,
    Activity,
    Clock,
    Collapse,
    Table,
    Hub,
    Science,
    Flag,
    Minus,
    Plus,
    CheckCircle,
    Circle,
    Cancel,
    ChevronLeft,
    MoreVert,
    Fullscreen,
    Image,
}

/**
 * Resolve a semantic icon to a real vector.
 *
 * Material keeps the existing filled-when-selected, outlined-when-not pattern.
 * Lucide has a single weight, so selection stays the accent tint/tile. Any
 * Lucide key without a mapping falls back to Material in this one place.
 */
internal fun medosIcon(
    icon: MedosIcon,
    style: IconStyle,
    selected: Boolean = false,
): ImageVector = resolveMedosIcon(icon, style, selected)

/** Single resolution point. [lucide] is injectable so the fallback path stays testable. */
internal fun resolveMedosIcon(
    icon: MedosIcon,
    style: IconStyle,
    selected: Boolean = false,
    lucide: (MedosIcon) -> ImageVector? = ::lucideIcon,
): ImageVector = when (style) {
    IconStyle.Material -> materialIcon(icon, selected)
    IconStyle.Lucide -> lucide(icon) ?: materialIcon(icon, selected)
}

internal fun materialIcon(icon: MedosIcon, selected: Boolean): ImageVector = when (icon) {
    MedosIcon.Home -> if (selected) Icons.Filled.Home else Icons.Outlined.Home
    MedosIcon.Search -> if (selected) Icons.Filled.Search else Icons.Outlined.Search
    MedosIcon.Qbank -> if (selected) Icons.Filled.School else Icons.Outlined.School
    MedosIcon.Clinical -> if (selected) Icons.Filled.MenuBook else Icons.Outlined.MenuBook
    MedosIcon.More -> if (selected) Icons.Filled.MoreHoriz else Icons.Outlined.MoreHoriz
    MedosIcon.Settings -> if (selected) Icons.Filled.Settings else Icons.Outlined.Settings
    MedosIcon.Library -> if (selected) Icons.Filled.MenuBook else Icons.Outlined.MenuBook
    MedosIcon.Modules -> if (selected) Icons.Filled.Folder else Icons.Outlined.Folder
    MedosIcon.Logs -> if (selected) Icons.Filled.Description else Icons.Outlined.Description
    MedosIcon.Calculator -> if (selected) Icons.Filled.Calculate else Icons.Outlined.Calculate
    MedosIcon.Drug -> if (selected) Icons.Filled.Medication else Icons.Outlined.Medication
    MedosIcon.Emergency -> if (selected) Icons.Filled.LocalHospital else Icons.Outlined.LocalHospital
    MedosIcon.Back -> if (selected) Icons.Filled.ArrowBack else Icons.Outlined.ArrowBack
    MedosIcon.Close -> if (selected) Icons.Filled.Close else Icons.Outlined.Close
    MedosIcon.ChevronRight -> if (selected) Icons.Filled.KeyboardArrowRight else Icons.Outlined.KeyboardArrowRight
    MedosIcon.Expand -> if (selected) Icons.Filled.ExpandMore else Icons.Outlined.ExpandMore
    MedosIcon.Refresh -> if (selected) Icons.Filled.Refresh else Icons.Outlined.Refresh
    MedosIcon.Lock -> if (selected) Icons.Filled.Lock else Icons.Outlined.Lock
    MedosIcon.Upload -> if (selected) Icons.Filled.Upload else Icons.Outlined.Upload
    MedosIcon.CloudUpload -> if (selected) Icons.Filled.CloudUpload else Icons.Outlined.CloudUpload
    MedosIcon.History -> if (selected) Icons.Filled.History else Icons.Outlined.History
    MedosIcon.Book, MedosIcon.BookOpen ->
        if (selected) Icons.Filled.Book else Icons.Outlined.Book
    MedosIcon.Folder, MedosIcon.FolderSearch, MedosIcon.FolderOpen ->
        if (selected) Icons.Filled.FolderOpen else Icons.Outlined.FolderOpen
    MedosIcon.Hint -> if (selected) Icons.Filled.Lightbulb else Icons.Outlined.Lightbulb
    MedosIcon.Mark -> if (selected) Icons.Filled.Bookmark else Icons.Outlined.Bookmark
    MedosIcon.List -> if (selected) Icons.Filled.List else Icons.Outlined.List
    MedosIcon.Play -> if (selected) Icons.Filled.PlayArrow else Icons.Outlined.PlayArrow
    MedosIcon.Pause -> if (selected) Icons.Filled.Pause else Icons.Outlined.Pause
    MedosIcon.Timer -> if (selected) Icons.Filled.Timer else Icons.Outlined.Timer
    MedosIcon.Check -> if (selected) Icons.Filled.Check else Icons.Outlined.Check
    MedosIcon.Warning -> if (selected) Icons.Filled.Warning else Icons.Outlined.Warning
    MedosIcon.Info -> if (selected) Icons.Filled.Info else Icons.Outlined.Info
    MedosIcon.Bug -> if (selected) Icons.Filled.BugReport else Icons.Outlined.BugReport
    MedosIcon.Menu -> if (selected) Icons.Filled.Menu else Icons.Outlined.Menu
    MedosIcon.News -> if (selected) Icons.Filled.Newspaper else Icons.Outlined.Newspaper
    MedosIcon.Palette -> if (selected) Icons.Filled.Palette else Icons.Outlined.Palette
    MedosIcon.Type -> if (selected) Icons.Filled.TextFields else Icons.Outlined.TextFields
    MedosIcon.LayoutGrid -> if (selected) Icons.Filled.GridView else Icons.Outlined.GridView
    MedosIcon.ListFilter -> if (selected) Icons.Filled.FilterList else Icons.Outlined.FilterList
    MedosIcon.Sun -> if (selected) Icons.Filled.LightMode else Icons.Outlined.LightMode
    MedosIcon.Moon -> if (selected) Icons.Filled.DarkMode else Icons.Outlined.DarkMode
    MedosIcon.Monitor -> if (selected) Icons.Filled.Monitor else Icons.Outlined.Monitor
    MedosIcon.User -> if (selected) Icons.Filled.Person else Icons.Outlined.Person
    MedosIcon.Copy -> if (selected) Icons.Filled.ContentCopy else Icons.Outlined.ContentCopy
    MedosIcon.Trash -> if (selected) Icons.Filled.Delete else Icons.Outlined.Delete
    MedosIcon.Database -> if (selected) Icons.Filled.Storage else Icons.Outlined.Storage
    MedosIcon.HardDrive -> if (selected) Icons.Filled.Storage else Icons.Outlined.Storage
    MedosIcon.Shield -> if (selected) Icons.Filled.Shield else Icons.Outlined.Shield
    MedosIcon.Logout -> if (selected) Icons.Filled.Logout else Icons.Outlined.Logout
    MedosIcon.File -> if (selected) Icons.Filled.Description else Icons.Outlined.Description
    MedosIcon.Syringe -> if (selected) Icons.Filled.Vaccines else Icons.Outlined.Vaccines
    MedosIcon.Heart -> if (selected) Icons.Filled.Favorite else Icons.Outlined.Favorite
    MedosIcon.Graduation -> if (selected) Icons.Filled.School else Icons.Outlined.School
    MedosIcon.Activity -> if (selected) Icons.Filled.Timeline else Icons.Outlined.Timeline
    MedosIcon.Clock -> if (selected) Icons.Filled.Schedule else Icons.Outlined.Schedule
    MedosIcon.Collapse -> if (selected) Icons.Filled.ExpandLess else Icons.Outlined.ExpandLess
    MedosIcon.Table -> if (selected) Icons.Filled.TableChart else Icons.Outlined.TableChart
    MedosIcon.Hub -> if (selected) Icons.Filled.Hub else Icons.Outlined.Hub
    MedosIcon.Science -> if (selected) Icons.Filled.Science else Icons.Outlined.Science
    MedosIcon.Flag -> if (selected) Icons.Filled.Flag else Icons.Outlined.Flag
    MedosIcon.Minus -> if (selected) Icons.Filled.Remove else Icons.Outlined.Remove
    MedosIcon.Plus -> if (selected) Icons.Filled.Add else Icons.Outlined.Add
    MedosIcon.Circle -> if (selected) Icons.Filled.RadioButtonUnchecked else Icons.Outlined.RadioButtonUnchecked
    MedosIcon.CheckCircle -> if (selected) Icons.Filled.CheckCircle else Icons.Outlined.CheckCircle
    MedosIcon.Cancel -> if (selected) Icons.Filled.Cancel else Icons.Outlined.Cancel
    MedosIcon.ChevronLeft -> if (selected) Icons.Filled.NavigateBefore else Icons.Outlined.NavigateBefore
    MedosIcon.MoreVert -> if (selected) Icons.Filled.MoreVert else Icons.Outlined.MoreVert
    MedosIcon.Fullscreen -> if (selected) Icons.Filled.Fullscreen else Icons.Outlined.Fullscreen
    MedosIcon.Image -> if (selected) Icons.Filled.Image else Icons.Outlined.Image
}

/** Null means "unmapped": [resolveMedosIcon] then falls back to the Material vector. */
internal fun lucideIcon(icon: MedosIcon): ImageVector? = when (icon) {
    MedosIcon.Home -> Lucide.House
    MedosIcon.Search -> Lucide.Search
    MedosIcon.Qbank -> Lucide.School
    MedosIcon.Clinical -> Lucide.Stethoscope
    MedosIcon.More -> Lucide.Ellipsis
    MedosIcon.Settings -> Lucide.Settings
    MedosIcon.Library -> Lucide.Library
    MedosIcon.Modules -> Lucide.FolderSearch
    MedosIcon.Logs -> Lucide.ScrollText
    MedosIcon.Calculator -> Lucide.Calculator
    MedosIcon.Drug -> Lucide.Pill
    MedosIcon.Emergency -> Lucide.Phone
    MedosIcon.Back -> Lucide.ArrowLeft
    MedosIcon.Close -> Lucide.X
    MedosIcon.ChevronRight -> Lucide.ChevronRight
    MedosIcon.Expand -> Lucide.ChevronDown
    MedosIcon.Refresh -> Lucide.RefreshCw
    MedosIcon.Lock -> Lucide.Lock
    MedosIcon.Upload -> Lucide.Upload
    MedosIcon.CloudUpload -> Lucide.CloudUpload
    MedosIcon.History -> Lucide.History
    MedosIcon.Book -> Lucide.Book
    MedosIcon.BookOpen -> Lucide.Book
    MedosIcon.Folder -> Lucide.Folder
    MedosIcon.FolderOpen -> Lucide.FolderOpen
    MedosIcon.FolderSearch -> Lucide.FolderSearch
    MedosIcon.Hint -> Lucide.Lightbulb
    MedosIcon.Mark -> Lucide.Bookmark
    MedosIcon.List -> Lucide.List
    MedosIcon.Play -> Lucide.Play
    MedosIcon.Pause -> Lucide.Pause
    MedosIcon.Timer -> Lucide.Timer
    MedosIcon.Check -> Lucide.Check
    MedosIcon.Warning -> Lucide.TriangleAlert
    MedosIcon.Info -> Lucide.Info
    MedosIcon.Bug -> Lucide.Bug
    MedosIcon.Menu -> Lucide.Menu
    MedosIcon.News -> Lucide.Newspaper
    MedosIcon.Palette -> Lucide.Palette
    MedosIcon.Type -> Lucide.Type
    MedosIcon.LayoutGrid -> Lucide.LayoutGrid
    MedosIcon.ListFilter -> Lucide.ListFilter
    MedosIcon.Sun -> Lucide.Sun
    MedosIcon.Moon -> Lucide.Moon
    MedosIcon.Monitor -> Lucide.Monitor
    MedosIcon.User -> Lucide.UserRound
    MedosIcon.Copy -> Lucide.Copy
    MedosIcon.Trash -> Lucide.Trash2
    MedosIcon.Database -> Lucide.Database
    MedosIcon.HardDrive -> Lucide.HardDrive
    MedosIcon.Shield -> Lucide.ShieldCheck
    MedosIcon.Logout -> Lucide.LogOut
    MedosIcon.File -> Lucide.FileText
    MedosIcon.Syringe -> Lucide.Syringe
    MedosIcon.Heart -> Lucide.HeartPulse
    MedosIcon.Graduation -> Lucide.GraduationCap
    MedosIcon.Activity -> Lucide.Activity
    MedosIcon.Clock -> Lucide.Clock
    MedosIcon.Collapse -> Lucide.ChevronUp
    MedosIcon.Table -> Lucide.Table
    MedosIcon.Hub -> Lucide.Network
    MedosIcon.Science -> Lucide.FlaskConical
    MedosIcon.Flag -> Lucide.Flag
    MedosIcon.Minus -> Lucide.Minus
    MedosIcon.Plus -> Lucide.Plus
    MedosIcon.Circle -> Lucide.Circle
    MedosIcon.CheckCircle -> Lucide.CircleCheck
    MedosIcon.Cancel -> Lucide.CircleX
    MedosIcon.ChevronLeft -> Lucide.ChevronLeft
    MedosIcon.MoreVert -> Lucide.EllipsisVertical
    MedosIcon.Fullscreen -> Lucide.Maximize
    MedosIcon.Image -> Lucide.Image
}

/** Primary-navigation icon resolver. Lucide is a real vector set, not renamed Material. */
internal fun navIcon(item: BottomNavItem, style: IconStyle, selected: Boolean): ImageVector =
    medosIcon(icon = item.iconKey, style = style, selected = selected)
