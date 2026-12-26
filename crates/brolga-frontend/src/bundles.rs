//! Names the lifter and the compiler share for resource bundles. For each base name that a
//! program class could pass to `ResourceBundle.getBundle` as a constant and that has bundle
//! classes on the class path, the compiler generates [`BUNDLE_TABLE`] methods, one per
//! [`GET_BUNDLE_DESCRIPTORS`] entry. The lifter sends a `getBundle` call whose name is that
//! constant to the matching method, which passes the classes to the library.

pub const RESOURCE_BUNDLE: &str = "java/util/ResourceBundle";

/// The class the compiler generates to hold each base name's bundle classes.
pub const BUNDLE_TABLE: &str = "brolga/internal/BundleTable";

/// The library interface of a bundle class's factory. Its static `declared` lists what a direct
/// `Control.newBundle` call can name, and the compiler replaces the interface for a program that
/// makes such a call.
pub const BUNDLE_FACTORY: &str = "brolga/internal/BundleFactory";

pub const NEW_BUNDLE: &str = "newBundle";

pub const NEW_BUNDLE_DESCRIPTOR: &str = "(Ljava/lang/String;Ljava/util/Locale;Ljava/lang/String;\
     Ljava/lang/ClassLoader;Z)Ljava/util/ResourceBundle;";

/// The library entry the table calls: `getBundle` with the found classes as a trailing
/// `Object[]`.
pub const HIDDEN_GET_BUNDLE: &str = "__jrtGetBundle";

/// The `getBundle` overloads that search the class path. Each takes the base name first.
pub const GET_BUNDLE_DESCRIPTORS: [&str; 6] = [
    "(Ljava/lang/String;)Ljava/util/ResourceBundle;",
    "(Ljava/lang/String;Ljava/util/Locale;)Ljava/util/ResourceBundle;",
    "(Ljava/lang/String;Ljava/util/Locale;Ljava/lang/ClassLoader;)Ljava/util/ResourceBundle;",
    "(Ljava/lang/String;Ljava/util/ResourceBundle$Control;)Ljava/util/ResourceBundle;",
    "(Ljava/lang/String;Ljava/util/Locale;Ljava/util/ResourceBundle$Control;)Ljava/util/ResourceBundle;",
    "(Ljava/lang/String;Ljava/util/Locale;Ljava/lang/ClassLoader;Ljava/util/ResourceBundle$Control;)Ljava/util/ResourceBundle;",
];

/// The [`HIDDEN_GET_BUNDLE`] descriptor for a `getBundle` descriptor.
pub fn hidden_descriptor(descriptor: &str) -> String {
    let (params, ret) = descriptor
        .split_once(')')
        .expect("a method descriptor has a `)`");
    format!("{params}[Ljava/lang/Object;){ret}")
}

/// The [`BUNDLE_TABLE`] method for base name `base`, as written in the program: `bundle_` and
/// the name's bytes in hex, so any name gives a valid method name.
pub fn table_method(base: &str) -> String {
    let mut name = String::with_capacity(7 + 2 * base.len());
    name.push_str("bundle_");
    for byte in base.bytes() {
        name.push_str(&format!("{byte:02x}"));
    }
    name
}

/// The base name a [`table_method`] name encodes.
pub fn base_of_table_method(method: &str) -> Option<String> {
    let hex = method.strip_prefix("bundle_")?;
    let bytes = (0..hex.len())
        .step_by(2)
        .map(|i| u8::from_str_radix(hex.get(i..i + 2)?, 16).ok())
        .collect::<Option<Vec<u8>>>()?;
    String::from_utf8(bytes).ok()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn table_methods_round_trip() {
        assert_eq!(table_method("a.B"), "bundle_612e42");
        assert_eq!(
            base_of_table_method("bundle_612e42").as_deref(),
            Some("a.B")
        );
        assert_eq!(base_of_table_method("load_612e42"), None);
    }

    #[test]
    fn hidden_descriptor_appends_the_classes() {
        assert_eq!(
            hidden_descriptor(GET_BUNDLE_DESCRIPTORS[1]),
            "(Ljava/lang/String;Ljava/util/Locale;[Ljava/lang/Object;)Ljava/util/ResourceBundle;"
        );
    }
}
