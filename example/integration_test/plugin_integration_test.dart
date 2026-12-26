// Runs the plugin for real on a device or emulator:
//
//   cd example
//   flutter test integration_test
//
// Android saves need no permission on Android 10 and higher. On iOS, the
// image test triggers the "add to Photos" permission prompt the first time.

import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:folder_file_saver/folder_file_saver.dart';
import 'package:folder_file_saver_example/main.dart';
import 'package:integration_test/integration_test.dart';
import 'package:path_provider/path_provider.dart';

/// Leaves no test files behind. Not possible in iOS Photos, which has no paths.
void deleteAfterTest(SavedFile saved) {
  final path = saved.path;
  if (path != null) addTearDown(() => File(path).deleteSync());
}

void main() {
  IntegrationTestWidgetsFlutterBinding.ensureInitialized();

  testWidgets('saves a text file into a custom folder', (tester) async {
    final saved = await saveFileToCustomFolder();
    deleteAfterTest(saved);

    expect(saved.name, startsWith('note'));
    expect(saved.path, contains('Notes'));
    expect(File(saved.path!).existsSync(), isTrue);
  });

  testWidgets('saving the same name again keeps every file', (tester) async {
    final directory = await getTemporaryDirectory();
    final file = File('${directory.path}/again.txt')..writeAsStringSync('x');

    // Android itself only numbers the files up to "again (31).txt".
    final names = <String>{};
    for (var i = 0; i < 40; i++) {
      final saved = await saver.saveFile(file.path);
      deleteAfterTest(saved);
      names.add(saved.name);
    }

    expect(names, hasLength(40));
    expect(names, everyElement(allOf(startsWith('again'), endsWith('.txt'))));
  });

  testWidgets('saves a resized image', (tester) async {
    final saved = await saveResizedImage();
    deleteAfterTest(saved);

    expect(saved.name, 'sample.png');
    if (Platform.isAndroid) {
      expect(saved.location, SaveLocation.pictures);
    } else {
      expect(saved.location, SaveLocation.photos);
    }
  });

  testWidgets('a missing file throws fileNotFound', (tester) async {
    await expectLater(
      saver.saveFile('/does/not/exist.txt'),
      throwsA(
        isA<FolderFileSaverException>().having(
          (e) => e.code,
          'code',
          FolderFileSaverErrorCode.fileNotFound,
        ),
      ),
    );
  });

  testWidgets('an HTTP error throws downloadFailed', (tester) async {
    await expectLater(
      saver.saveFromUrl(
        'https://www.w3.org/WAI/ER/tests/xhtml/testfiles/resources/pdf/missing.pdf',
      ),
      throwsA(
        isA<FolderFileSaverException>().having(
          (e) => e.code,
          'code',
          FolderFileSaverErrorCode.downloadFailed,
        ),
      ),
    );
  });
}
