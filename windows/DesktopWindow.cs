using System;
using System.Collections.Generic;
using System.ComponentModel;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Ink;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;
using Microsoft.Win32;

namespace OpenNote.Windows
{
    internal sealed class DesktopWindow : Window
    {
        private static readonly Brush TextInk = Brush("#17263D");
        private static readonly Brush Muted = Brush("#526783");
        private static readonly Brush Accent = Brush("#2456D9");
        private static readonly Brush Surface = Brush("#FFFFFF");
        private static readonly Brush Edge = Brush("#D8E2F0");
        private static readonly Brush Workspace = Brush("#EAF0F7");
        private static readonly Style ButtonStyle = MakeButtonStyle();
        private const string AllNotebooks = "All notebooks";
        private static readonly string[] ToolNames = { "Pen", "Highlighter", "Eraser", "Select" };
        private static readonly string[] Papers = { "Blank", "Ruled", "Grid", "Dotted" };
        private static readonly string[] Formats = { "A4 portrait", "A4 landscape", "Letter portrait" };
        private static readonly Color[] ColorsForInk = {
            Color.FromRgb(24, 36, 59), Color.FromRgb(36, 86, 217), Color.FromRgb(186, 37, 53),
            Color.FromRgb(30, 124, 87), Color.FromRgb(113, 73, 194), Color.FromRgb(246, 193, 58)
        };

        private Library library;
        private readonly NotebookStore store;
        private readonly DriveSignIn drive;
        private readonly DispatcherTimer saveTimer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(450) };
        private readonly Dictionary<Page, PageHistory> history = new Dictionary<Page, PageHistory>();
        private readonly ListBox notes = new ListBox();
        private readonly ComboBox folders = new ComboBox();
        private readonly ComboBox paper = new ComboBox();
        private readonly ComboBox format = new ComboBox();
        private readonly ComboBox zoom = new ComboBox();
        private readonly TextBlock title = Label("", 23, TextInk);
        private readonly TextBlock counter = Label("", 13, Muted);
        private readonly TextBlock status = Label("Local library", 12, Muted);
        private readonly TextBlock widthLabel = Label("", 12, Muted);
        private readonly TextBlock opacityLabel = Label("", 12, Muted);
        private readonly TextBlock driveStatus = Label("", 12, Muted);
        private readonly Slider width = new Slider { Minimum = 1, Maximum = 40, Width = 92, Value = 3 };
        private readonly Slider opacity = new Slider { Minimum = 1, Maximum = 100, Width = 92, Value = 100 };
        private readonly Button[] tools = new Button[4];
        private readonly Button[] swatches = new Button[ColorsForInk.Length];
        private readonly ScrollViewer viewport = new ScrollViewer();
        private readonly InkCanvas canvas = new InkCanvas { ClipToBounds = true };
        private readonly DockPanel editor = new DockPanel();
        private readonly StackPanel emptyState = new StackPanel
        {
            HorizontalAlignment = HorizontalAlignment.Center,
            VerticalAlignment = VerticalAlignment.Center
        };
        private TextBlock emptyTitle, emptyMessage;
        private Button emptyCreate, addPage;
        private readonly Border sheet = new Border { BorderBrush = Edge, BorderThickness = new Thickness(1), Child = null };
        private Button back, next, removePage, undo, redo, rename, removeNote, import, syncButton, disconnectButton;
        private Notebook active;
        private Page current;
        private bool updating;
        private bool replacingInk;
        private bool dirty;
        private bool syncing;
        private CancellationTokenSource driveConnect;
        private int tool;
        private int color;
        private readonly double[] widths = { 3, 18 };
        private readonly double[] opacities = { 100, 35 };
        private readonly int[] colors = { 0, 5 };

        public DesktopWindow(NotebookStore store, Library library)
        {
            this.store = store;
            this.library = library;
            drive = new DriveSignIn(store.DirectoryPath);
            Title = "OpenNote";
            Width = 1200;
            Height = 820;
            MinWidth = 740;
            MinHeight = 510;
            WindowStartupLocation = WindowStartupLocation.CenterScreen;
            FontFamily = new FontFamily("Segoe UI");
            FontSize = 13;
            Background = Workspace;
            Foreground = TextInk;
            Content = Build();
            saveTimer.Tick += (sender, args) => { saveTimer.Stop(); Save(false); };
            Closing += OnClosing;
            PreviewKeyDown += OnShortcut;
            RefreshLibrary(library.Notes.FirstOrDefault(note => note.Id == library.SelectedId) ?? library.Notes.FirstOrDefault());
            RefreshDrive();
            SelectTool(0);
        }

        private UIElement Build()
        {
            var root = new Grid { Background = Workspace };
            root.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(232) });
            root.ColumnDefinitions.Add(new ColumnDefinition());
            root.Children.Add(BuildLibrary());
            Grid.SetColumn(editor, 1);
            root.Children.Add(editor);
            emptyTitle = Label("Start with a new page", 24, TextInk);
            emptyTitle.HorizontalAlignment = HorizontalAlignment.Center;
            emptyTitle.FontWeight = FontWeights.SemiBold;
            emptyState.Children.Add(emptyTitle);
            emptyMessage = Label("Create a notebook to start writing with a pen or mouse.", 13, Muted);
            emptyMessage.Margin = new Thickness(0, 7, 0, 13);
            emptyState.Children.Add(emptyMessage);
            emptyCreate = Add(emptyState, "+ Create notebook", NewNotebook);
            emptyCreate.HorizontalAlignment = HorizontalAlignment.Center;
            Grid.SetColumn(emptyState, 1);
            root.Children.Add(emptyState);

            var header = new StackPanel { Background = Surface };
            DockPanel.SetDock(header, Dock.Top);
            editor.Children.Add(header);
            var heading = new DockPanel { Margin = new Thickness(20, 13, 20, 8), LastChildFill = true };
            var file = Row();
            Add(file, "Export PNG", Export);
            DockPanel.SetDock(file, Dock.Right);
            heading.Children.Add(file);
            title.FontWeight = FontWeights.SemiBold;
            title.TextTrimming = TextTrimming.CharacterEllipsis;
            heading.Children.Add(title);
            header.Children.Add(heading);

            var toolbar = new WrapPanel { Margin = new Thickness(17, 0, 16, 4) };
            undo = Add(toolbar, "Undo", () => Undo(false));
            redo = Add(toolbar, "Redo", () => Undo(true));
            for (var index = 0; index < tools.Length; index++)
            {
                var selected = index;
                tools[index] = Add(toolbar, ToolNames[index], () => SelectTool(selected));
            }
            for (var index = 0; index < swatches.Length; index++)
            {
                var selected = index;
                var dot = new System.Windows.Shapes.Ellipse { Width = 14, Height = 14, Fill = new SolidColorBrush(ColorsForInk[index]) };
                swatches[index] = Add(toolbar, dot, () => { color = selected; UpdateInkTool(); });
                swatches[index].Padding = new Thickness(7);
                var name = new[] { "Navy", "Blue", "Red", "Green", "Purple", "Yellow" }[index];
                swatches[index].ToolTip = name;
                System.Windows.Automation.AutomationProperties.SetName(swatches[index], name);
            }
            header.Children.Add(toolbar);

            var settings = new WrapPanel { Margin = new Thickness(20, 0, 15, 10) };
            settings.Children.Add(widthLabel);
            settings.Children.Add(width);
            opacityLabel.Margin = new Thickness(14, 0, 5, 0);
            settings.Children.Add(opacityLabel);
            settings.Children.Add(opacity);
            width.ValueChanged += (sender, args) => UpdateInkTool();
            opacity.ValueChanged += (sender, args) => UpdateInkTool();
            Configure(paper, Papers, "Paper pattern");
            Configure(format, Formats, "Page size");
            Configure(zoom, new[] { "Fit page", "100%", "150%" }, "Zoom");
            settings.Children.Add(paper);
            settings.Children.Add(format);
            settings.Children.Add(zoom);
            paper.SelectionChanged += (sender, args) => ChangePaper();
            format.SelectionChanged += (sender, args) => ChangePaper();
            zoom.SelectionChanged += (sender, args) => FitPage();
            zoom.SelectedIndex = 0;
            header.Children.Add(settings);

            var footer = new DockPanel { Background = Surface, LastChildFill = false };
            DockPanel.SetDock(footer, Dock.Bottom);
            editor.Children.Add(footer);
            var pageControls = Row();
            pageControls.Margin = new Thickness(13, 5, 0, 5);
            back = Add(pageControls, "‹ Previous", () => GoToPage(active.CurrentPage - 1));
            counter.Margin = new Thickness(8, 0, 8, 0);
            pageControls.Children.Add(counter);
            next = Add(pageControls, "Next ›", () => GoToPage(active.CurrentPage + 1));
            addPage = Add(pageControls, "+ Page", AddPage);
            removePage = Add(pageControls, "Delete page", DeletePage);
            footer.Children.Add(pageControls);
            status.Margin = new Thickness(12, 0, 19, 0);
            DockPanel.SetDock(status, Dock.Right);
            footer.Children.Add(status);

            viewport.HorizontalScrollBarVisibility = ScrollBarVisibility.Auto;
            viewport.VerticalScrollBarVisibility = ScrollBarVisibility.Auto;
            viewport.Padding = new Thickness(18);
            viewport.SizeChanged += (sender, args) => FitPage();
            sheet.HorizontalAlignment = HorizontalAlignment.Center;
            sheet.VerticalAlignment = VerticalAlignment.Center;
            sheet.Child = canvas;
            viewport.Content = sheet;
            editor.Children.Add(viewport);
            canvas.SelectionMoved += (sender, args) => CommitInk();
            canvas.SelectionResized += (sender, args) => CommitInk();
            return root;
        }

        private UIElement BuildLibrary()
        {
            var panel = new DockPanel { Background = Brush("#F7FAFE"), Margin = new Thickness(13) };
            var header = new StackPanel();
            DockPanel.SetDock(header, Dock.Top);
            var brand = Label("OpenNote", 27, TextInk);
            brand.FontWeight = FontWeights.Bold;
            brand.Margin = new Thickness(5, 8, 0, 0);
            header.Children.Add(brand);
            var preview = Label("WINDOWS PREVIEW", 10, Accent);
            preview.FontWeight = FontWeights.SemiBold;
            preview.Margin = new Thickness(6, 4, 0, 19);
            header.Children.Add(preview);
            var buttons = Row();
            Add(buttons, "+ Notebook", NewNotebook);
            Add(buttons, "+ Folder", NewFolder);
            header.Children.Add(buttons);
            import = Add(header, "Import pages…", Import);
            import.HorizontalAlignment = HorizontalAlignment.Stretch;
            import.ToolTip = "PNG, JPEG, or a page ZIP exported from a tablet";
            syncButton = Add(header, "Connect Google Drive…", SyncDrive);
            disconnectButton = Add(header, "Disconnect Drive", DisconnectDrive);
            driveStatus.Margin = new Thickness(5, 4, 5, 0);
            driveStatus.TextWrapping = TextWrapping.Wrap;
            header.Children.Add(driveStatus);
            folders.Margin = new Thickness(3, 13, 3, 9);
            System.Windows.Automation.AutomationProperties.SetName(folders, "Folders");
            folders.SelectionChanged += (sender, args) => { if (!updating) RefreshNotes(null); };
            header.Children.Add(folders);
            panel.Children.Add(header);

            var actions = Row();
            actions.Margin = new Thickness(0, 8, 0, 0);
            DockPanel.SetDock(actions, Dock.Bottom);
            rename = Add(actions, "Rename", RenameNotebook);
            removeNote = Add(actions, "Delete", DeleteNotebook);
            panel.Children.Add(actions);

            notes.BorderThickness = new Thickness(0);
            notes.Background = Brushes.Transparent;
            var itemStyle = new Style(typeof(ListBoxItem));
            itemStyle.Setters.Add(new Setter(Control.PaddingProperty, new Thickness(9, 8, 8, 8)));
            itemStyle.Setters.Add(new Setter(Control.HorizontalContentAlignmentProperty, HorizontalAlignment.Stretch));
            var itemText = new FrameworkElementFactory(typeof(TextBlock));
            itemText.SetBinding(TextBlock.TextProperty, new System.Windows.Data.Binding("Name"));
            itemText.SetValue(TextBlock.TextTrimmingProperty, TextTrimming.CharacterEllipsis);
            notes.ItemTemplate = new DataTemplate { VisualTree = itemText };
            notes.ItemContainerStyle = itemStyle;
            ScrollViewer.SetHorizontalScrollBarVisibility(notes, ScrollBarVisibility.Disabled);
            notes.SelectionChanged += (sender, args) => { if (!updating) Activate(notes.SelectedItem as Notebook); };
            System.Windows.Automation.AutomationProperties.SetName(notes, "Notebooks");
            panel.Children.Add(notes);
            return new Border { Background = panel.Background, BorderBrush = Edge, BorderThickness = new Thickness(0, 0, 1, 0), Child = panel };
        }

        private void RefreshLibrary(Notebook selected)
        {
            var filter = folders.SelectedIndex > 0 ? folders.SelectedItem as string : null;
            updating = true;
            folders.Items.Clear();
            folders.Items.Add(AllNotebooks);
            foreach (var folder in library.Folders.OrderBy(name => name, StringComparer.CurrentCultureIgnoreCase))
                folders.Items.Add(folder);
            folders.SelectedIndex = filter == null ? 0 : Math.Max(0, folders.Items.IndexOf(filter));
            updating = false;
            RefreshNotes(selected);
        }

        private void RefreshNotes(Notebook selected)
        {
            var filter = folders.SelectedIndex > 0 ? folders.SelectedItem as string : null;
            updating = true;
            notes.ItemsSource = library.Notes.Where(note => filter == null || note.Folder == filter).ToList();
            notes.SelectedItem = selected;
            if (notes.SelectedIndex < 0 && notes.Items.Count > 0) notes.SelectedIndex = 0;
            updating = false;
            Activate(notes.SelectedItem as Notebook);
        }

        private void Activate(Notebook notebook)
        {
            active = notebook;
            title.Text = active == null ? "Notebooks" : active.Name;
            var pendingPreview = active != null && active.PreviewPending;
            var preview = active != null && active.TabletPreview;
            rename.IsEnabled = active != null && !preview;
            removeNote.IsEnabled = active != null;
            editor.IsEnabled = active != null && !pendingPreview;
            emptyState.Visibility = active == null || pendingPreview ? Visibility.Visible : Visibility.Collapsed;
            emptyTitle.Text = pendingPreview ? "Waiting for the tablet preview" : "Start with a new page";
            emptyMessage.Text = pendingPreview ? "Open OpenNote on the tablet, let it sync, then sync again here."
                : "Create a notebook to start writing with a pen or mouse.";
            emptyCreate.Visibility = pendingPreview ? Visibility.Collapsed : Visibility.Visible;
            sheet.Visibility = active == null || pendingPreview ? Visibility.Hidden : Visibility.Visible;
            canvas.IsHitTestVisible = !preview;
            status.Text = preview ? "Tablet preview · read-only" : "Local library";
            current = null;
            if (active != null && !pendingPreview) GoToPage(active.CurrentPage);
            else UpdatePageControls();
            UpdateInkTool();
            if (library.SelectedId != (active == null ? null : active.Id))
            {
                library.SelectedId = active == null ? null : active.Id;
                MarkDirty();
            }
        }

        private void GoToPage(int index)
        {
            if (active == null || index < 0 || index >= active.Pages.Count) return;
            var page = active.Pages[index];
            StrokeCollection strokes;
            Brush background;
            try
            {
                strokes = NotebookStore.Decode(page.Ink);
                background = PageBackground(page);
            }
            catch (Exception)
            {
                current = null;
                sheet.Visibility = Visibility.Hidden;
                status.Text = "Could not open the page";
                UpdatePageControls();
                return;
            }
            current = page;
            if (active.CurrentPage != index) { active.CurrentPage = index; MarkDirty(); }
            SetInk(strokes);
            sheet.Visibility = Visibility.Visible;
            ApplyPaper(background);
            UpdatePageControls();
        }

        private void SetInk(StrokeCollection strokes)
        {
            replacingInk = true;
            canvas.Select(new StrokeCollection());
            canvas.Strokes.StrokesChanged -= InkChanged;
            canvas.Strokes = strokes;
            canvas.Strokes.StrokesChanged += InkChanged;
            replacingInk = false;
        }

        private void ApplyPaper(Brush background = null)
        {
            updating = true;
            canvas.Width = current.Width;
            canvas.Height = current.Height;
            canvas.Background = background ?? (current.HasImage ? canvas.Background : PaperBrush(current.Paper));
            paper.IsEnabled = format.IsEnabled = !current.HasImage;
            paper.SelectedIndex = current.HasImage ? -1 : current.Paper;
            format.ItemsSource = current.TabletWidth > 0 ? Formats.Concat(new[] { "Tablet size" }).ToArray() : Formats;
            format.SelectedIndex = current.HasImage ? -1 : current.TabletWidth > 0 ? 3 : current.Format;
            updating = false;
            FitPage();
        }

        private void FitPage()
        {
            if (current == null || viewport.ActualWidth <= 40 || viewport.ActualHeight <= 40) return;
            var fit = Math.Min((viewport.ActualWidth - 42) / current.Width, (viewport.ActualHeight - 42) / current.Height);
            var factor = zoom.SelectedIndex == 2 ? 1.5 : zoom.SelectedIndex == 1 ? 1 : Math.Min(1, fit);
            sheet.LayoutTransform = new ScaleTransform(factor, factor);
        }

        private void ChangePaper()
        {
            if (updating || current == null || current.HasImage || paper.SelectedIndex < 0 || format.SelectedIndex < 0) return;
            var previousFormat = current.TabletWidth > 0 ? 3 : current.Format;
            if (current.Paper == paper.SelectedIndex && previousFormat == format.SelectedIndex) return;
            RememberPage();
            var oldWidth = current.Width;
            var oldHeight = current.Height;
            current.Paper = paper.SelectedIndex;
            if (format.SelectedIndex < Formats.Length)
            {
                current.Format = format.SelectedIndex;
                current.TabletWidth = current.TabletHeight = 0;
            }
            if (oldWidth != current.Width || oldHeight != current.Height)
            {
                var scale = Math.Min(current.Width / oldWidth, current.Height / oldHeight);
                replacingInk = true;
                canvas.Strokes.Transform(new Matrix(scale, 0, 0, scale, 0, 0), true);
                replacingInk = false;
                current.Ink = NotebookStore.Encode(canvas.Strokes);
            }
            ApplyPaper();
            MarkDirty();
            UpdatePageControls();
        }

        private void InkChanged(object sender, StrokeCollectionChangedEventArgs args) { CommitInk(); }

        private void CommitInk()
        {
            if (replacingInk || current == null || active.TabletPreview) return;
            var ink = NotebookStore.Encode(canvas.Strokes);
            if (ink == current.Ink) return;
            RememberPage();
            current.Ink = ink;
            MarkDirty();
            UpdatePageControls();
        }

        private void RememberPage()
        {
            if (!history.ContainsKey(current)) history.Add(current, new PageHistory());
            var entry = history[current];
            entry.Before.Add(new Snapshot(current));
            if (entry.Before.Count > 30) entry.Before.RemoveAt(0);
            entry.After.Clear();
        }

        private void Undo(bool forward)
        {
            if (current == null || !history.ContainsKey(current)) return;
            var entry = history[current];
            var source = forward ? entry.After : entry.Before;
            var destination = forward ? entry.Before : entry.After;
            if (source.Count == 0) return;
            var snapshot = source[source.Count - 1];
            source.RemoveAt(source.Count - 1);
            destination.Add(new Snapshot(current));
            current.Ink = snapshot.Ink;
            current.Paper = snapshot.Paper;
            current.Format = snapshot.Format;
            current.TabletWidth = snapshot.TabletWidth;
            current.TabletHeight = snapshot.TabletHeight;
            SetInk(NotebookStore.Decode(current.Ink));
            ApplyPaper();
            MarkDirty();
            UpdatePageControls();
        }

        private void UpdatePageControls()
        {
            counter.Text = active == null ? "" : String.Format("{0} / {1}", active.CurrentPage + 1, active.Pages.Count);
            back.IsEnabled = active != null && active.CurrentPage > 0;
            next.IsEnabled = active != null && active.CurrentPage + 1 < active.Pages.Count;
            removePage.IsEnabled = active != null && !active.TabletPreview && active.Pages.Count > 1;
            addPage.IsEnabled = active != null && !active.TabletPreview;
            var entry = current != null && history.ContainsKey(current) ? history[current] : null;
            undo.IsEnabled = entry != null && entry.Before.Count > 0;
            redo.IsEnabled = entry != null && entry.After.Count > 0;
        }

        private void AddPage()
        {
            if (current == null || active.TabletPreview) return;
            var index = active.CurrentPage + 1;
            active.Pages.Insert(index, current.HasImage
                ? new Page { Format = current.Width > current.Height ? 1 : 0 }
                : new Page { Format = current.Format, Paper = current.Paper,
                    TabletWidth = current.TabletWidth, TabletHeight = current.TabletHeight });
            GoToPage(index);
            MarkDirty();
        }

        private void DeletePage()
        {
            if (active == null || active.Pages.Count <= 1 || !Confirm("Delete this page?")) return;
            history.Remove(active.Pages[active.CurrentPage]);
            active.Pages.RemoveAt(active.CurrentPage);
            GoToPage(Math.Min(active.CurrentPage, active.Pages.Count - 1));
            MarkDirty();
        }

        private void NewNotebook()
        {
            var name = Prompt("New notebook", "");
            if (name == null) return;
            var notebook = new Notebook { Name = name, Folder = folders.SelectedIndex > 0 ? (string)folders.SelectedItem : "" };
            library.Notes.Insert(0, notebook);
            RefreshNotes(notebook);
            MarkDirty();
        }

        private async void Import()
        {
            var dialog = new OpenFileDialog
            {
                Filter = "OpenNote page images|*.zip;*.png;*.jpg;*.jpeg",
                Title = "Select pages exported from a tablet",
                CheckFileExists = true
            };
            if (dialog.ShowDialog(this) != true) return;
            var path = dialog.FileName;
            var folder = folders.SelectedIndex > 0 ? (string)folders.SelectedItem : "";
            import.IsEnabled = false;
            try
            {
                var pages = await Task.Run(() => PageImport.Read(path));
                AddImportedNotebook(Path.GetFileNameWithoutExtension(path), folder, pages);
            }
            catch (Exception error)
            {
                MessageBox.Show(this, error.Message, "OpenNote — import error", MessageBoxButton.OK, MessageBoxImage.Error);
            }
            finally { import.IsEnabled = true; }
        }

        private void AddImportedNotebook(string name, string folder, List<Page> pages)
        {
            var baseName = String.IsNullOrWhiteSpace(name) ? "Imported pages" : name.Trim();
            var uniqueName = baseName;
            for (var number = 2; library.Notes.Any(note => String.Equals(note.Name, uniqueName, StringComparison.CurrentCultureIgnoreCase)); number++)
                uniqueName = baseName + " (" + number + ")";
            var notebook = new Notebook { Name = uniqueName, Folder = folder, Pages = pages };
            library.Notes.Insert(0, notebook);
            updating = true;
            folders.SelectedIndex = folder.Length == 0 ? 0 : folders.Items.IndexOf(folder);
            updating = false;
            RefreshNotes(notebook);
            MarkDirty();
        }

        private void RefreshDrive()
        {
            syncButton.Content = drive.Connected ? "Sync with Google Drive" : "Connect Google Drive…";
            disconnectButton.Visibility = drive.Connected ? Visibility.Visible : Visibility.Collapsed;
            if (!drive.Connected) driveStatus.Text = "Drive disconnected";
            else if (String.IsNullOrEmpty(driveStatus.Text) || driveStatus.Text == "Drive disconnected")
                driveStatus.Text = "Drive connected";
        }

        private async void SyncDrive()
        {
            if (syncing)
            {
                if (driveConnect != null) driveConnect.Cancel();
                return;
            }
            if (!Save(true)) return;
            string credentials = null;
            if (!drive.Connected)
            {
                var dialog = new OpenFileDialog { Filter = "Google Desktop OAuth client|*.json",
                    Title = "Choose the Desktop OAuth client JSON for OpenNote", CheckFileExists = true };
                if (dialog.ShowDialog(this) != true) return;
                credentials = dialog.FileName;
            }
            syncing = true;
            var root = (UIElement)Content;
            driveStatus.Text = credentials == null ? "Checking Google Drive…" : "Continue sign-in in your browser…";
            try
            {
                if (credentials != null)
                {
                    driveConnect = new CancellationTokenSource();
                    var cancellation = driveConnect.Token;
                    syncButton.Content = "Cancel Google sign-in";
                    try { await Task.Run(() => drive.Connect(credentials, cancellation)); }
                    finally
                    {
                        driveConnect.Dispose();
                        driveConnect = null;
                    }
                }
                if (!Save(true)) return;
                root.IsEnabled = false;
                saveTimer.Stop();
                driveStatus.Text = "Checking Google Drive…";
                var snapshot = store.Copy(library);
                var result = await Task.Run(() => DriveExchange.Sync(store, snapshot, drive));
                ApplySyncResult(result.Library);
                driveStatus.Text = result.UploadError != null ? "Upload pending. Sync again to retry."
                    : result.Pending > 0 ? result.Pending + " notebook(s) waiting for a tablet to sync."
                    : "Synced " + DateTime.Now.ToString("t");
                if (result.PreviewWaiting > 0 && result.UploadError == null)
                    driveStatus.Text = result.PreviewWaiting + " tablet preview(s) requested. Sync on the tablet, then sync again here.";
                driveStatus.ToolTip = result.UploadError;
            }
            catch (OperationCanceledException) { driveStatus.Text = "Google sign-in cancelled"; }
            catch (Exception error)
            {
                driveStatus.Text = "Sync failed";
                MessageBox.Show(this, error.Message, "OpenNote — sync error", MessageBoxButton.OK, MessageBoxImage.Error);
            }
            finally
            {
                syncing = false;
                root.IsEnabled = true;
                RefreshDrive();
            }
        }

        private void ApplySyncResult(Library updated)
        {
            var oldPages = library.Notes.ToDictionary(note => note.Id, note => note.Pages);
            foreach (var note in updated.Notes)
            {
                List<Page> previous;
                if (!oldPages.TryGetValue(note.Id, out previous)) continue;
                for (var i = 0; i < Math.Min(previous.Count, note.Pages.Count); i++)
                {
                    var old = previous[i];
                    var page = note.Pages[i];
                    if (old.Ink == page.Ink && old.Paper == page.Paper && old.Format == page.Format &&
                        old.Width == page.Width && old.Height == page.Height && old.BackgroundImage == page.BackgroundImage)
                        note.Pages[i] = old;
                }
            }
            var kept = new HashSet<Page>(updated.Notes.SelectMany(note => note.Pages));
            foreach (var discarded in history.Keys.Where(page => !kept.Contains(page)).ToArray()) history.Remove(discarded);
            library = updated;
            dirty = false;
            RefreshLibrary(library.Notes.FirstOrDefault(note => note.Id == library.SelectedId));
        }

        private void DisconnectDrive()
        {
            try { drive.Disconnect(); RefreshDrive(); }
            catch (IOException error) { MessageBox.Show(this, error.Message, "OpenNote — Drive error"); }
        }

        private void NewFolder()
        {
            var name = Prompt("New folder", "");
            if (name == null) return;
            if (String.Equals(name, AllNotebooks, StringComparison.CurrentCultureIgnoreCase) ||
                library.Folders.Contains(name, StringComparer.CurrentCultureIgnoreCase))
            {
                MessageBox.Show(this, "A folder with this name already exists.", "OpenNote");
                return;
            }
            library.Folders.Add(name);
            RefreshLibrary(active);
            folders.SelectedItem = name;
            MarkDirty();
        }

        private void RenameNotebook()
        {
            if (active == null) return;
            var name = Prompt("Rename notebook", active.Name);
            if (name == null) return;
            active.Name = name;
            RefreshNotes(active);
            MarkDirty();
        }

        private void DeleteNotebook()
        {
            if (active == null || !Confirm("Remove “" + active.Name + "” from this computer? Any tablet copy is kept.")) return;
            if (active.CloudRevision.HasValue || active.PendingRevision.HasValue)
            {
                if (library.HiddenTabletNotes == null) library.HiddenTabletNotes = new List<string>();
                library.HiddenTabletNotes.Add(active.Id);
            }
            foreach (var page in active.Pages) history.Remove(page);
            library.Notes.Remove(active);
            RefreshNotes(null);
            MarkDirty();
        }

        private bool Confirm(string question)
        {
            return MessageBox.Show(this, question, "OpenNote", MessageBoxButton.YesNo,
                MessageBoxImage.Question, MessageBoxResult.No) == MessageBoxResult.Yes;
        }

        private string Prompt(string caption, string initial)
        {
            var dialog = new Window { Owner = this, Title = caption, Width = 385, SizeToContent = SizeToContent.Height,
                WindowStartupLocation = WindowStartupLocation.CenterOwner, ResizeMode = ResizeMode.NoResize, ShowInTaskbar = false,
                Background = Surface, Foreground = TextInk, FontFamily = FontFamily, FontSize = FontSize };
            var panel = new StackPanel { Margin = new Thickness(20) };
            panel.Children.Add(Label("Name", 13, TextInk));
            var text = new TextBox { Text = initial, MaxLength = 80, Padding = new Thickness(7), Margin = new Thickness(0, 6, 0, 10) };
            panel.Children.Add(text);
            var actions = Row();
            actions.HorizontalAlignment = HorizontalAlignment.Right;
            var cancel = Add(actions, "Cancel", () => dialog.DialogResult = false);
            cancel.IsCancel = true;
            var apply = Add(actions, "Save", () => dialog.DialogResult = true);
            apply.IsDefault = true;
            apply.IsEnabled = !String.IsNullOrWhiteSpace(text.Text);
            text.TextChanged += (sender, args) => apply.IsEnabled = !String.IsNullOrWhiteSpace(text.Text);
            panel.Children.Add(actions);
            dialog.Content = panel;
            dialog.Loaded += (sender, args) => { text.Focus(); text.SelectAll(); };
            return dialog.ShowDialog() == true ? text.Text.Trim() : null;
        }

        private void SelectTool(int index)
        {
            tool = index;
            if (tool < 2)
            {
                updating = true;
                width.Value = widths[tool];
                opacity.Value = opacities[tool];
                color = colors[tool];
                updating = false;
            }
            UpdateInkTool();
        }

        private void UpdateInkTool()
        {
            if (updating) return;
            var editable = active != null && !active.TabletPreview;
            for (var i = 0; i < tools.Length; i++)
            {
                tools[i].Background = i == tool ? Brush("#DCE7FF") : Surface;
                tools[i].IsEnabled = editable;
            }
            for (var i = 0; i < swatches.Length; i++)
            {
                swatches[i].BorderBrush = i == color ? Accent : Edge;
                swatches[i].IsEnabled = editable && tool < 2;
            }
            width.IsEnabled = opacity.IsEnabled = editable && tool < 2;
            widthLabel.Text = String.Format("Width {0:0}  ", width.Value);
            opacityLabel.Text = String.Format("Opacity {0:0}%", opacity.Value);
            canvas.EditingMode = tool == 2 ? InkCanvasEditingMode.EraseByStroke : tool == 3 ? InkCanvasEditingMode.Select : InkCanvasEditingMode.Ink;
            canvas.EditingModeInverted = InkCanvasEditingMode.EraseByStroke;
            if (tool >= 2) return;
            widths[tool] = width.Value;
            opacities[tool] = opacity.Value;
            colors[tool] = color;
            var rgb = ColorsForInk[color];
            canvas.DefaultDrawingAttributes = new DrawingAttributes
            {
                Color = Color.FromArgb((byte)Math.Round(255 * opacity.Value / 100), rgb.R, rgb.G, rgb.B),
                Width = width.Value,
                Height = tool == 1 ? width.Value * .55 : width.Value,
                StylusTip = tool == 1 ? StylusTip.Rectangle : StylusTip.Ellipse,
                IgnorePressure = tool == 1,
                FitToCurve = true
            };
        }

        private void MarkDirty()
        {
            dirty = true;
            status.Text = "Saving…";
            saveTimer.Stop();
            saveTimer.Start();
        }

        private bool Save(bool showError)
        {
            if (!dirty) return true;
            try
            {
                store.Save(library);
                dirty = false;
                status.Text = "Saved on this computer";
                return true;
            }
            catch (Exception error)
            {
                status.Text = "Could not save";
                if (showError) MessageBox.Show(this, error.Message, "OpenNote — save error", MessageBoxButton.OK, MessageBoxImage.Error);
                return false;
            }
        }

        private void OnClosing(object sender, CancelEventArgs args)
        {
            if (syncing)
            {
                if (driveConnect != null) driveConnect.Cancel();
                args.Cancel = true;
                return;
            }
            saveTimer.Stop();
            args.Cancel = !Save(true);
        }

        private void OnShortcut(object sender, KeyEventArgs args)
        {
            if (Keyboard.Modifiers != ModifierKeys.Control) return;
            if (args.Key == Key.N) NewNotebook();
            else if (args.Key == Key.Z) Undo(false);
            else if (args.Key == Key.Y) Undo(true);
            else if (args.Key == Key.S) Save(true);
            else return;
            args.Handled = true;
        }

        private void Export()
        {
            if (current == null) return;
            var dialog = new SaveFileDialog { Filter = "PNG image|*.png", AddExtension = true, FileName = "OpenNote-page.png" };
            if (dialog.ShowDialog(this) != true) return;
            try { ExportPage(dialog.FileName); status.Text = "Page exported as PNG"; }
            catch (Exception error) { MessageBox.Show(this, error.Message, "OpenNote — export error"); }
        }

        private void ExportPage(string path)
        {
            var drawing = new DrawingVisual();
            using (var context = drawing.RenderOpen())
            {
                var bounds = new Rect(0, 0, current.Width, current.Height);
                context.PushClip(new RectangleGeometry(bounds));
                context.DrawRectangle(canvas.Background, null, bounds);
                canvas.Strokes.Draw(context);
                context.Pop();
            }
            if (current.HasImage)
                SavePng(drawing, path, current.ImageWidth, current.ImageHeight, 96 * current.ImageWidth / current.Width);
            else SavePng(drawing, path, (int)current.Width, (int)current.Height);
        }

        private static Brush PageBackground(Page page)
        {
            if (!page.HasImage) return PaperBrush(page.Paper);
            var bounds = new Rect(0, 0, 1, 1);
            var drawing = new DrawingGroup();
            drawing.Children.Add(new GeometryDrawing(Brushes.White, null, new RectangleGeometry(bounds)));
            drawing.Children.Add(new ImageDrawing(PageImport.Decode(page), bounds));
            var brush = new DrawingBrush(drawing) { Stretch = Stretch.Fill };
            brush.Freeze();
            return brush;
        }

        private static Brush PaperBrush(int pattern)
        {
            if (pattern == 0) return Brushes.White;
            var ink = new Pen(Brush("#DFE7F3"), 1);
            var tile = new DrawingGroup();
            using (var context = tile.Open())
            {
                context.DrawRectangle(Brushes.White, null, new Rect(0, 0, 24, 24));
                if (pattern == 3) context.DrawEllipse(Brush("#B8C8DE"), null, new Point(12, 12), 1.2, 1.2);
                else
                {
                    context.DrawLine(ink, new Point(0, 23.5), new Point(24, 23.5));
                    if (pattern == 2) context.DrawLine(ink, new Point(23.5, 0), new Point(23.5, 24));
                }
            }
            var brush = new DrawingBrush(tile) { TileMode = TileMode.Tile, ViewportUnits = BrushMappingMode.Absolute,
                Viewport = new Rect(0, 0, 24, 24), Stretch = Stretch.None };
            brush.Freeze();
            return brush;
        }

        private static void SavePng(Visual visual, string path, int width, int height, double dpi = 96)
        {
            var bitmap = new RenderTargetBitmap(width, height, dpi, dpi, PixelFormats.Pbgra32);
            bitmap.Render(visual);
            var encoder = new PngBitmapEncoder();
            encoder.Frames.Add(BitmapFrame.Create(bitmap));
            using (var output = File.Create(path)) encoder.Save(output);
        }

        private static void Configure(ComboBox list, string[] choices, string name)
        {
            list.ItemsSource = choices;
            list.Margin = new Thickness(10, 0, 0, 0);
            list.MinWidth = 85;
            System.Windows.Automation.AutomationProperties.SetName(list, name);
        }

        private static Brush Brush(string hex)
        {
            var brush = (SolidColorBrush)new BrushConverter().ConvertFromString(hex);
            brush.Freeze();
            return brush;
        }

        private static TextBlock Label(string text, double size, Brush color)
        {
            return new TextBlock { Text = text, FontSize = size, Foreground = color, VerticalAlignment = VerticalAlignment.Center };
        }

        private static StackPanel Row() { return new StackPanel { Orientation = Orientation.Horizontal }; }

        private static Button Add(Panel panel, object label, Action action)
        {
            var button = new Button { Content = label, Style = ButtonStyle, Margin = new Thickness(3, 3, 3, 3) };
            button.Click += (sender, args) => action();
            panel.Children.Add(button);
            return button;
        }

        private static Style MakeButtonStyle()
        {
            var template = new ControlTemplate(typeof(Button));
            var chrome = new FrameworkElementFactory(typeof(Border), "chrome");
            chrome.SetValue(Border.CornerRadiusProperty, new CornerRadius(7));
            chrome.SetValue(Border.BackgroundProperty, new TemplateBindingExtension(Control.BackgroundProperty));
            chrome.SetValue(Border.BorderBrushProperty, new TemplateBindingExtension(Control.BorderBrushProperty));
            chrome.SetValue(Border.BorderThicknessProperty, new Thickness(1));
            chrome.SetValue(Border.PaddingProperty, new TemplateBindingExtension(Control.PaddingProperty));
            var presenter = new FrameworkElementFactory(typeof(ContentPresenter));
            presenter.SetValue(FrameworkElement.HorizontalAlignmentProperty, HorizontalAlignment.Center);
            presenter.SetValue(FrameworkElement.VerticalAlignmentProperty, VerticalAlignment.Center);
            chrome.AppendChild(presenter);
            template.VisualTree = chrome;
            var hover = new Trigger { Property = IsMouseOverProperty, Value = true };
            hover.Setters.Add(new Setter(Border.BorderBrushProperty, Accent, "chrome"));
            template.Triggers.Add(hover);
            var pressed = new Trigger { Property = ButtonBase.IsPressedProperty, Value = true };
            pressed.Setters.Add(new Setter(Border.BackgroundProperty, Brush("#DCE7FF"), "chrome"));
            template.Triggers.Add(pressed);
            var style = new Style(typeof(Button));
            style.Setters.Add(new Setter(Control.TemplateProperty, template));
            style.Setters.Add(new Setter(Control.BackgroundProperty, Surface));
            style.Setters.Add(new Setter(Control.BorderBrushProperty, Edge));
            style.Setters.Add(new Setter(Control.ForegroundProperty, TextInk));
            style.Setters.Add(new Setter(Control.PaddingProperty, new Thickness(9, 5, 9, 5)));
            var disabled = new Trigger { Property = IsEnabledProperty, Value = false };
            disabled.Setters.Add(new Setter(OpacityProperty, .47));
            style.Triggers.Add(disabled);
            return style;
        }

        internal void Verify(string directory)
        {
            if (active == null || current == null) throw new InvalidOperationException("Missing test notebook");
            canvas.Strokes.Add(new Stroke(new StylusPointCollection {
                new StylusPoint(95, 145, .22f), new StylusPoint(160, 117, .65f), new StylusPoint(225, 145, .95f),
                new StylusPoint(285, 169, .6f), new StylusPoint(355, 137, .3f)
            }, canvas.DefaultDrawingAttributes.Clone()));
            SelectTool(1);
            canvas.Strokes.Add(new Stroke(new StylusPointCollection {
                new StylusPoint(95, 190), new StylusPoint(355, 190)
            }, canvas.DefaultDrawingAttributes.Clone()));
            if (canvas.Strokes.Count != 2 || canvas.Strokes[1].DrawingAttributes.Color.A != 89)
                throw new InvalidOperationException("Ink attributes failed");
            Undo(false);
            if (canvas.Strokes.Count != 1) throw new InvalidOperationException("Undo failed");
            Undo(true);
            if (canvas.Strokes.Count != 2) throw new InvalidOperationException("Redo failed");
            AddPage();
            format.SelectedIndex = 1;
            paper.SelectedIndex = 3;
            if (active.Pages.Count != 2 || current.Format != 1 || current.Paper != 3) throw new InvalidOperationException("Page settings failed");
            GoToPage(0);
            if (canvas.Strokes.Count != 2) throw new InvalidOperationException("Page navigation failed");
            if (!Save(false)) throw new IOException("Saving failed");
            var reopened = store.Load();
            var first = reopened.Notes[0].Pages[0];
            if (NotebookStore.Decode(first.Ink).Count != 2 || reopened.Notes[0].Pages[1].Format != 1)
                throw new InvalidDataException("Reopening failed");
            DriveExchange.Verify(directory, reopened.Notes[0]);
            var image = Path.Combine(directory, "page.png");
            ExportPage(image);
            var landscape = Path.Combine(directory, "landscape.png");
            GoToPage(1);
            ExportPage(landscape);
            var jpeg = Path.Combine(directory, "landscape.jpg");
            using (var input = File.OpenRead(landscape))
            using (var output = File.Create(jpeg))
            {
                var encoder = new JpegBitmapEncoder();
                encoder.Frames.Add(BitmapFrame.Create(input, BitmapCreateOptions.None, BitmapCacheOption.OnLoad));
                encoder.Save(output);
            }
            var zip = Path.Combine(directory, "Tablet notebook.zip");
            using (var file = File.Create(zip))
            using (var archive = new ZipArchive(file, ZipArchiveMode.Create))
            {
                WriteZipPage(archive, "page-10.png", image);
                WriteZipPage(archive, "page-2.jpg", jpeg);
            }
            var imported = Task.Run(() => PageImport.Read(zip)).GetAwaiter().GetResult();
            if (imported.Count != 2 || imported[0].ImageWidth != 1123 || imported[1].ImageHeight != 1123 ||
                !imported.All(page => page.HasImage) || PageImport.Read(image).Count != 1)
                throw new InvalidDataException("Image or numbered ZIP import failed");
            var previewLibrary = new Library();
            var tabletLibrary = new TabletLibrary();
            var richNotebook = new TabletBook { Id = "rich", Name = "Tablet preview test", Folder = "Classes", Modified = 12 };
            tabletLibrary.Books.Add(richNotebook.Id, richNotebook);
            var requested = DriveExchange.ReconcilePreviews(previewLibrary, tabletLibrary, book => null);
            if (requested.Count != 1 || !previewLibrary.Notes.Single().PreviewPending)
                throw new InvalidOperationException("Missing rich notebook preview was not requested");
            DriveExchange.ReconcilePreviews(previewLibrary, tabletLibrary, book => imported);
            var preview = previewLibrary.Notes.Single();
            if (!preview.TabletPreview || preview.PreviewPending || !preview.LocalOnly || preview.Pages.Count != 2 ||
                DriveExchange.Reconcile(previewLibrary, tabletLibrary, 20).Count != 0)
                throw new InvalidOperationException("Tablet preview was not read-only");
            richNotebook.Trashed = true;
            DriveExchange.ReconcilePreviews(previewLibrary, tabletLibrary, book => imported);
            if (previewLibrary.Notes.Count != 0) throw new InvalidOperationException("Trashed previews were not removed");
            var duplicate = Path.Combine(directory, "duplicate.zip");
            using (var file = File.Create(duplicate))
            using (var archive = new ZipArchive(file, ZipArchiveMode.Create))
            {
                WriteZipPage(archive, "page-2.png", image);
                WriteZipPage(archive, "page-2.jpg", jpeg);
            }
            var rejected = false;
            try { PageImport.Read(duplicate); }
            catch (InvalidDataException) { rejected = true; }
            if (!rejected) throw new InvalidDataException("Ambiguous page numbering was accepted");
            AddImportedNotebook("Tablet notebook", "Classes", imported);
            if (active.Folder != "Classes" || !current.HasImage || paper.IsEnabled || format.IsEnabled)
                throw new InvalidOperationException("Imported page background failed");
            GoToPage(1);
            SelectTool(0);
            var testAttributes = canvas.DefaultDrawingAttributes.Clone();
            testAttributes.Color = Colors.Red;
            testAttributes.Width = testAttributes.Height = 18;
            testAttributes.IgnorePressure = true;
            canvas.Strokes.Add(new Stroke(new StylusPointCollection {
                new StylusPoint(90, 360), new StylusPoint(355, 360)
            }, testAttributes));
            var annotated = Path.Combine(directory, "annotated.png");
            ExportPage(annotated);
            using (var input = File.OpenRead(annotated))
            {
                var bitmap = BitmapFrame.Create(input, BitmapCreateOptions.PreservePixelFormat, BitmapCacheOption.OnLoad);
                if (bitmap.PixelWidth != 794 || bitmap.PixelHeight != 1123)
                    throw new InvalidDataException("Imported page dimensions changed");
                var pixels = new byte[4];
                new FormatConvertedBitmap(bitmap, PixelFormats.Bgra32, null, 0)
                    .CopyPixels(new Int32Rect(120, 360, 1, 1), pixels, 4, 0);
                if (pixels[2] < 230 || pixels[1] > 30) throw new InvalidDataException("Annotation missing from exported image");
            }
            if (!Save(false)) throw new IOException("Saving imported pages failed");
            var savedImport = store.Load().Notes.First(note => note.Name == "Tablet notebook");
            if (savedImport.Pages.Count != 2 || !savedImport.Pages[1].HasImage ||
                NotebookStore.Decode(savedImport.Pages[1].Ink).Count != 1)
                throw new InvalidDataException("Imported background and annotations did not survive reopening");
            var root = (FrameworkElement)Content;
            root.Measure(new Size(1200, 820));
            root.Arrange(new Rect(0, 0, 1200, 820));
            root.UpdateLayout();
            SavePng(root, Path.Combine(directory, "window.png"), 1200, 820);
        }

        private static void WriteZipPage(ZipArchive archive, string name, string path)
        {
            using (var input = File.OpenRead(path))
            using (var output = archive.CreateEntry(name).Open()) input.CopyTo(output);
        }

        private sealed class Snapshot
        {
            public readonly string Ink;
            public readonly int Paper, Format;
            public readonly double TabletWidth, TabletHeight;
            public Snapshot(Page page)
            {
                Ink = page.Ink; Paper = page.Paper; Format = page.Format;
                TabletWidth = page.TabletWidth; TabletHeight = page.TabletHeight;
            }
        }

        private sealed class PageHistory
        {
            public readonly List<Snapshot> Before = new List<Snapshot>();
            public readonly List<Snapshot> After = new List<Snapshot>();
        }
    }
}
