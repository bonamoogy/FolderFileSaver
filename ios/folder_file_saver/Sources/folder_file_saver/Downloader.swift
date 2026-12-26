import Foundation

/// Downloads a URL to a local file.
enum Downloader {
  /// Downloads `urlString` into `outputDirectory` and returns the file. The
  /// name is `fileName` if given, otherwise it comes from the server or the URL.
  static func download(
    _ urlString: String,
    to outputDirectory: URL,
    fileName: String?,
    headers: [String: String]
  ) async throws -> URL {
    guard let url = URL(string: urlString),
          let scheme = url.scheme?.lowercased(),
          scheme == "http" || scheme == "https"
    else {
      throw SaverError(.invalidArgument, "Only http and https URLs are supported: \(urlString)")
    }

    var request = URLRequest(url: url, timeoutInterval: 30)
    for (field, value) in headers {
      request.setValue(value, forHTTPHeaderField: field)
    }

    let (downloaded, response) = try await fetch(request, headers: headers, into: outputDirectory)

    if let http = response as? HTTPURLResponse, !(200...299).contains(http.statusCode) {
      try? FileManager.default.removeItem(at: downloaded)
      throw SaverError(.downloadFailed, "HTTP \(http.statusCode) from \(urlString)")
    }

    let name = FileNames.downloadName(
      preferred: fileName,
      suggested: response.suggestedFilename,
      fallback: "download_\(Int(Date().timeIntervalSince1970))")
    let target = outputDirectory.appendingPathComponent(name)
    do {
      try FileManager.default.moveItem(at: downloaded, to: target)
    } catch {
      throw SaverError(.saveFailed, "Could not store the download: \(error.localizedDescription)")
    }
    return target
  }

  /// Runs a download task. The system deletes its temporary file as soon as
  /// the completion handler returns, so the file is moved into `directory` first.
  /// URLSession follows redirects on its own; `RedirectHandler` picks their headers.
  private static func fetch(
    _ request: URLRequest,
    headers: [String: String],
    into directory: URL
  ) async throws -> (URL, URLResponse) {
    let session = URLSession(
      configuration: .default, delegate: RedirectHandler(headers: headers), delegateQueue: nil)
    // A session keeps its delegate alive until it is invalidated.
    defer { session.finishTasksAndInvalidate() }

    return try await withCheckedThrowingContinuation { continuation in
      let task = session.downloadTask(with: request) { location, response, error in
        if let error = error {
          continuation.resume(throwing: SaverError(
            .downloadFailed,
            "Could not download \(request.url?.absoluteString ?? ""): \(error.localizedDescription)"))
          return
        }
        guard let location = location, let response = response else {
          continuation.resume(throwing: SaverError(.downloadFailed, "Empty response"))
          return
        }

        let kept = directory.appendingPathComponent(UUID().uuidString)
        do {
          try FileManager.default.moveItem(at: location, to: kept)
          continuation.resume(returning: (kept, response))
        } catch {
          continuation.resume(throwing: SaverError(
            .saveFailed, "Could not keep the downloaded file: \(error.localizedDescription)"))
        }
      }
      task.resume()
    }
  }
}

/// Keeps the caller's headers on redirects within the same host. They may hold
/// credentials, so once a redirect leaves that host only harmless ones are sent.
private final class RedirectHandler: NSObject, URLSessionTaskDelegate {
  private var headers: [String: String]

  init(headers: [String: String]) {
    self.headers = headers
  }

  func urlSession(
    _ session: URLSession,
    task: URLSessionTask,
    willPerformHTTPRedirection response: HTTPURLResponse,
    newRequest request: URLRequest,
    completionHandler: @escaping (URLRequest?) -> Void
  ) {
    var redirected = request
    for field in headers.keys {
      redirected.setValue(nil, forHTTPHeaderField: field)
    }
    headers = Redirects.headers(headers, from: response.url, to: request.url)
    for (field, value) in headers {
      redirected.setValue(value, forHTTPHeaderField: field)
    }
    completionHandler(redirected)
  }
}

/// Same rules as `FileUtils.headersAfterRedirect` on Android.
enum Redirects {
  private static let harmlessHeaders: Set<String> = [
    "accept", "accept-encoding", "accept-language", "user-agent",
  ]

  static func headers(_ headers: [String: String], from: URL?, to: URL?) -> [String: String] {
    if let from = from, let to = to, keepsHeaders(from: from, to: to) { return headers }
    return headers.filter { harmlessHeaders.contains($0.key.lowercased()) }
  }

  private static func keepsHeaders(from: URL, to: URL) -> Bool {
    guard let host = from.host?.lowercased(), host == to.host?.lowercased() else { return false }
    let (oldScheme, newScheme) = (from.scheme?.lowercased(), to.scheme?.lowercased())
    if oldScheme == newScheme { return port(of: from) == port(of: to) }
    return oldScheme == "http" && port(of: from) == 80
      && newScheme == "https" && port(of: to) == 443
  }

  private static func port(of url: URL) -> Int {
    url.port ?? (url.scheme?.lowercased() == "https" ? 443 : 80)
  }
}
