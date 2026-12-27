//! Names the lifter and the compiler share for the class path's service files. The compiler
//! reads them and generates [`SERVICE_TABLE`], with one method per service a program can load;
//! the lifter sends each `ServiceLoader.load` call with a class literal to that method.

use crate::hierarchy::ProgramMetadata;

pub const SERVICE_LOADER: &str = "java/util/ServiceLoader";

/// The class the compiler generates to hold every service's providers.
pub const SERVICE_TABLE: &str = "brolga/internal/ServiceTable";

/// A class with no members that the compiler generates when the class path lists a
/// `System.LoggerFinder` provider.
pub const LISTED_LOGGER_FINDER: &str = "brolga/internal/ListedLoggerFinder";

/// The service whose provider the JVM's `System.getLogger` logs through, as an internal name.
pub const LOGGER_FINDER: &str = "java/lang/System$LoggerFinder";

/// Whether a call of the static method `owner.name` gets a logger from a provider on the JVM.
/// The library's `System.getLogger` never does, so such a call is a finding.
pub(crate) fn needs_logger_finder(metadata: &ProgramMetadata, owner: &str, name: &str) -> bool {
    owner == "java/lang/System"
        && name == "getLogger"
        && metadata.get(LISTED_LOGGER_FINDER).is_some()
}

/// The library class through which the library asks for the class path's providers of the
/// services it loads itself. Its library copy finds none and its methods do nothing. When the class path lists a service of
/// [`PROVIDER_HOOKS`], the compiler generates a class of this name that takes the library copy's
/// place, and whose hooks call [`LISTED_PROVIDERS`] with their service's loader.
pub const CLASS_PATH_PROVIDERS: &str = "brolga/internal/ClassPathProviders";

/// The library class that does the work of [`CLASS_PATH_PROVIDERS`]'s hooks over a loader.
pub const LISTED_PROVIDERS: &str = "brolga/internal/ListedProviders";

/// One static method of [`CLASS_PATH_PROVIDERS`]. Its descriptor is `(params)ret`; the method of the
/// same name in [`LISTED_PROVIDERS`] takes the service's `ServiceLoader` first.
pub struct ProviderHook {
    pub name: &'static str,
    /// The service, as an internal name.
    pub service: &'static str,
    /// No parameter, or one reference.
    pub params: &'static str,
    pub ret: &'static str,
}

const ZONE_RULES_PROVIDER: &str = "java/time/zone/ZoneRulesProvider";
const CHRONOLOGY: &str = "java/time/chrono/Chronology";
const FILE_TYPE_DETECTOR: &str = "java/nio/file/spi/FileTypeDetector";
const HTTP_SERVER_PROVIDER: &str = "com/sun/net/httpserver/spi/HttpServerProvider";
const URL_HANDLER_PROVIDER: &str = "java/net/spi/URLStreamHandlerProvider";
const CONTENT_HANDLER_FACTORY: &str = "java/net/ContentHandlerFactory";

pub const PROVIDER_HOOKS: [ProviderHook; 7] = [
    ProviderHook {
        name: "registerZoneRulesProviders",
        service: ZONE_RULES_PROVIDER,
        params: "",
        ret: "V",
    },
    ProviderHook {
        name: "chronology",
        service: CHRONOLOGY,
        params: "Ljava/lang/String;",
        ret: "Ljava/time/chrono/Chronology;",
    },
    ProviderHook {
        name: "addChronologies",
        service: CHRONOLOGY,
        params: "Ljava/util/Set;",
        ret: "Ljava/util/Set;",
    },
    ProviderHook {
        name: "fileTypeDetectors",
        service: FILE_TYPE_DETECTOR,
        params: "",
        ret: "Ljava/util/List;",
    },
    ProviderHook {
        name: "httpServerProvider",
        service: HTTP_SERVER_PROVIDER,
        params: "Ljava/lang/String;",
        ret: "Lcom/sun/net/httpserver/spi/HttpServerProvider;",
    },
    ProviderHook {
        name: "urlStreamHandler",
        service: URL_HANDLER_PROVIDER,
        params: "Ljava/lang/String;",
        ret: "Ljava/net/URLStreamHandler;",
    },
    ProviderHook {
        name: "contentHandler",
        service: CONTENT_HANDLER_FACTORY,
        params: "Ljava/lang/String;",
        ret: "Ljava/net/ContentHandler;",
    },
];

/// The services [`PROVIDER_HOOKS`] load, whose service files every class path compile reads. When
/// one is listed, the service table holds them all.
pub const HOOKED_SERVICES: [&str; 6] = [
    ZONE_RULES_PROVIDER,
    CHRONOLOGY,
    FILE_TYPE_DETECTOR,
    HTTP_SERVER_PROVIDER,
    URL_HANDLER_PROVIDER,
    CONTENT_HANDLER_FACTORY,
];

/// The `ServiceLoader.load` overloads the lifter resolves. The table has a method with each
/// descriptor for every service.
pub const LOAD_DESCRIPTORS: [&str; 2] = [
    "(Ljava/lang/Class;)Ljava/util/ServiceLoader;",
    "(Ljava/lang/Class;Ljava/lang/ClassLoader;)Ljava/util/ServiceLoader;",
];

/// The [`SERVICE_TABLE`] method that loads `service`, an internal name such as `svc/Greeter`:
/// `load_` and the name's bytes in hex, so any class name gives a valid method name.
pub fn table_method(service: &str) -> String {
    let mut name = String::with_capacity(5 + 2 * service.len());
    name.push_str("load_");
    for byte in service.bytes() {
        name.push_str(&format!("{byte:02x}"));
    }
    name
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn table_methods_are_hex_names() {
        assert_eq!(table_method("a/B"), "load_612f42");
        assert_ne!(table_method("a/bc"), table_method("a/b/c"));
    }
}
