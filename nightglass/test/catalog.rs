use super::*;

#[test]
fn catalog_requires_a_receiver_key() {
    for key in ["".into(), "0".repeat(63), "g".repeat(64)] {
        let config = vec![("key".into(), key)];
        assert!(matches!(Bubo::load_catalog(config), Err(Error::Setting(_))));
    }
    let config = vec![("key".into(), "A".repeat(64))];
    let catalog = Bubo::load_catalog(config).unwrap();
    assert_eq!(catalog.channels.len(), 1);
    let channel = &catalog.channels[0];
    assert_eq!(channel.stream, STREAM);
    assert!(channel.headers.is_empty());
}
